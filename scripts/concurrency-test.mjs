// 高并发加固验证：唯一性 / 幂等 / 超额赎回竞态 / 分红双发竞态 / 批量失败隔离 / 日终核对
const BASE = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';

// 金额一律以"分"传输（后端 BIGINT 存分，见 AGENTS.md 代码约定 1）；
// 本脚本按"元"定义金额、×FEN 转分发送。每份额分红（dividendPerUnit）仍为元（单位值，非金额）。
const FEN = 100;

async function api(path, { method = 'GET', token, body } = {}) {
  const res = await fetch(BASE + path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: 'Bearer ' + token } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  return res.json();
}

async function login(username, password) {
  const j = await api('/auth/login', { method: 'POST', body: { username, password } });
  if (j.code !== 0) throw new Error('login failed: ' + JSON.stringify(j));
  return j.data.tokenValue;
}

const results = [];
function check(name, pass, detail) {
  results.push({ name, pass, detail });
  console.log((pass ? '  PASS ' : '  FAIL ') + name + ' — ' + detail);
}

(async () => {
  const admin = await login('admin', 'admin123');
  const prodPage = await api('/product/page?pageNo=1&pageSize=10', { token: admin });
  const navOf = (code) => Number(prodPage.data.list.find(x => x.productCode === code).nav);
  const navP2 = navOf('910002');
  

  // ---------- T1: 20 并发下单 → 单号全局唯一 ----------
  console.log('\n[T1] 20 并发申购下单（客户3 × 产品910003）');
  const t1 = await Promise.all(Array.from({ length: 20 }, (_, i) =>
    api('/trade/order/create', {
      method: 'POST', token: admin,
      body: { bizType: 0, customerId: 3, productId: 3, amount: (1000 + i) * FEN, clientReqId: 't1b-' + i },
    })));
  const t1ok = t1.filter(r => r.code === 0);
  const orderNos = new Set(t1ok.map(r => r.data.orderNo));
  t1.filter(r => r.code !== 0).forEach(r => console.log('  T1 失败详情:', JSON.stringify(r)));
  check('T1a 全部成功无 500', t1ok.length === 20, `${t1ok.length}/20 成功`);
  check('T1b 订单号唯一（号段服务）', orderNos.size === 20, `${orderNos.size}/20 唯一`);

  // ---------- T2: 幂等键重复提交 ----------
  console.log('\n[T2] 同一 clientReqId 重复提交两次');
  const reqId = 'idem2-' + Date.now();
  const first = await api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 0, customerId: 3, productId: 3, amount: 888 * FEN, clientReqId: reqId } });
  const second = await api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 0, customerId: 3, productId: 3, amount: 888 * FEN, clientReqId: reqId } });
  check('T2 两次返回同一订单（只建一单）', first.code === 0 && second.code === 0 && first.data.id === second.data.id,
    `order=${first.data.orderNo} 两次 id 相同=${first.data.id === second.data.id}`);

  // ---------- T3 前置：为客户1×产品2 建立持仓（全新库无存量持仓） ----------
  console.log('\n[T3-Setup] 客户1 申购 产品2 ¥100000 并完成缴款+确认+登记');
  await api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 0, customerId: 1, productId: 2, amount: 24000 * FEN, clientReqId: 'setup-holding' } });
  await api('/settlement/ensure-bills', { method: 'POST', token: admin });
  for (let i = 0; i < 30; i++) {
    const page = await api('/settlement/bill/page?bizType=0&status=PENDING&pageNo=1&pageSize=1', { token: admin });
    if (!page.data.list.length) break;
    await api('/settlement/purchase/confirm-arrival?billId=' + page.data.list[0].id, { method: 'POST', token: admin });
  }
  await api('/ta/batch-confirm', { method: 'POST', token: admin });

  // ---------- T3: 并发超额赎回（6 笔并发 × 6000 元，余额约 23403 份 ≈ 够 4 笔）----------
  const T3_REDEEM = 6000; // 元/笔
  console.log('\n[T3] 同一持仓并发赎回 6 笔 × 6000 元（余额约 23403 份）');
  const before = (await api('/holding/list-by-customer?customerId=1', { token: admin })).data;
  const holdingBefore = before.find(h => h.productId === '2');
  console.log('  赎回前持仓份额:', holdingBefore.shares);
  const t3 = await Promise.all(Array.from({ length: 6 }, (_, i) =>
    api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 1, customerId: 1, productId: 2, amount: T3_REDEEM * FEN, clientReqId: 't3b-' + i } })));
  const t3ids = t3.filter(r => r.code === 0).map(r => r.data.id);
  t3.filter(r => r.code !== 0).forEach(r => console.log('  T3 创建失败详情:', JSON.stringify(r)));
  // 缴款单补齐申购（T1/T2 申购单），并确认到账
  await api('/settlement/ensure-bills', { method: 'POST', token: admin });
  for (let i = 0; i < 12; i++) {
    const page = await api('/settlement/bill/page?bizType=0&status=PENDING&pageNo=1&pageSize=1', { token: admin });
    const bills = page.data.list;
    if (!bills.length) break;
    await api('/settlement/purchase/confirm-arrival?billId=' + bills[0].id, { method: 'POST', token: admin });
  }
  const batch1 = await api('/ta/batch-confirm', { method: 'POST', token: admin });
  console.log('  批量确认（含 T1/T2/T3）:', JSON.stringify(batch1.data));

  const after = (await api('/holding/list-by-customer?customerId=1', { token: admin })).data;
  const holdingAfter = after.find(h => h.productId === '2');
  const confirmedRedeemShares = batch1.data.confirmedRedeem * (T3_REDEEM / navP2);
  const expected = Number(holdingBefore.shares) - confirmedRedeemShares;
  check('T3a 批量确认响应无 500', batch1.code === 0, 'code=' + batch1.code);
  check('T3b 超额笔被拒未透支持仓', Number(holdingAfter.shares) >= 0,
    `after=${holdingAfter.shares}（赎回前 ${holdingBefore.shares}）`);
  check('T3c 持仓精确 = 余额 - Σ确认赎回份额', Math.abs(Number(holdingAfter.shares) - expected) < 0.05,
    `after=${holdingAfter.shares} vs expected≈${expected.toFixed(2)}（确认 ${batch1.data.confirmedRedeem} 笔）`);
  const failPart = batch1.data.failed >= 1 ? '超额笔被隔离计 failed' : '（无超额失败——余额充足）';
  console.log('  说明:', failPart, 'redeemShares/笔 =', (T3_REDEEM / navP2).toFixed(2));

  // ---------- T5: 批量确认失败隔离（缺少正式净值的已缴款订单） ----------
  console.log('\n[T5] 批量确认失败隔离（1 笔缺净值申购 + 1 笔正常申购）');
  const newProduct = await api('/product/create', { method: 'POST', token: admin, body: {
    productCode: '999998', name: '批量确认测试基金', type: 1, riskLevel: 'R1',
  } });
  if (newProduct.code !== 0) throw new Error('T5 测试产品创建失败: ' + newProduct.msg);
  const missingNav = await api('/trade/order/create', { method: 'POST', token: admin, body: {
    bizType: 0, customerId: 3, productId: newProduct.data, amount: 5000 * FEN, clientReqId: 't5-missing-nav-' + Date.now(),
  } });
  const normal = await api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 0, customerId: 3, productId: 3, amount: 5000 * FEN, clientReqId: 't5c-normal-' + Date.now() } });
  if (missingNav.code !== 0 || normal.code !== 0) throw new Error('T5 测试订单创建失败');
  await api('/settlement/ensure-bills', { method: 'POST', token: admin });
  for (let i = 0; i < 5; i++) {
    const page = await api('/settlement/bill/page?bizType=0&status=PENDING&pageNo=1&pageSize=1', { token: admin });
    if (!page.data.list.length) break;
    await api('/settlement/purchase/confirm-arrival?billId=' + page.data.list[0].id, { method: 'POST', token: admin });
  }
  const batch2 = await api('/ta/batch-confirm', { method: 'POST', token: admin });
  check('T5a 整批无 500（UnexpectedRollbackException 已修复）', batch2.code === 0, 'code=' + batch2.code);
  const waitingOrder = await api('/trade/order/detail?id=' + missingNav.data.id, { token: admin });
  const registeredOrder = await api('/trade/order/detail?id=' + normal.data.id, { token: admin });
  check('T5b 缺净值订单保留待确认，正常订单已登记',
    batch2.data?.failed >= 1 && waitingOrder.data?.status === 'PAID' && registeredOrder.data?.status === 'REGISTERED',
    JSON.stringify(batch2.data));

  // ---------- T4: 分红双发竞态 ----------
  console.log('\n[T4] 分红方案并发双发（红利再投 × 产品910001，持仓客户1）');
  const h1before = (await api('/holding/list-by-customer?customerId=1', { token: admin })).data.find(h => h.productId === '2');
  console.log('  再投前持仓份额:', h1before.shares);
  const plan = await api('/dividend/plan/create', { method: 'POST', token: admin, body: {
    productId: 2, recordDate: '2026-11-28', exNavDate: '2026-11-28', payDate: '2026-11-28',
    dividendPerUnit: 0.01, method: 1, remark: '并发双发验证',
  } });
  const planId = plan.data.id;
  await api('/dividend/plan/announce?planId=' + planId, { method: 'POST', token: admin });
  await api('/dividend/plan/generate?planId=' + planId, { method: 'POST', token: admin });
  const [pay1, pay2] = await Promise.all([
    api('/dividend/plan/pay?planId=' + planId, { method: 'POST', token: admin }),
    api('/dividend/plan/pay?planId=' + planId, { method: 'POST', token: admin }),
  ]);
  const okPays = [pay1, pay2].filter(r => r.code === 0).length;
  check('T4a 并发双发仅一次成功', okPays === 1, `成功 ${okPays}/2（败者 code=${(pay1.code !== 0 ? pay1 : pay2).code}）`);
  const h1after = (await api('/holding/list-by-customer?customerId=1', { token: admin })).data.find(h => h.productId === '2');
  const reinvestShares = (Number(h1before.shares) * 0.01 / navP2);
  check('T4b 再投份额只加一次（无翻倍）', Math.abs(Number(h1after.shares) - Number(h1before.shares) - reinvestShares) < 0.05,
    `+${(Number(h1after.shares) - Number(h1before.shares)).toFixed(2)} vs 预期 +${reinvestShares.toFixed(2)}`);

  // ---------- T6: 日终核对 ----------
  console.log('\n[T6] 日终核对（聚合 SQL 重算 vs 持仓表）');
  const dc = await api('/ta/daily-check', { method: 'POST', token: admin });
  check('T6 台账与持仓零差异', dc.code === 0 && dc.data.length === 0, `diffs=${dc.data.length}`);

  // ---------- 汇总 ----------
  const failed = results.filter(r => !r.pass);
  console.log('\n===== 结果: ' + (results.length - failed.length) + '/' + results.length + ' 通过 =====');
  if (failed.length) { failed.forEach(f => console.log('FAILED:', f.name, f.detail)); process.exit(1); }
})().catch(e => { console.error('TEST ABORT:', e); process.exit(1); });
