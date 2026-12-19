// 压测：50 并发下单唯一性 + 150 单批量确认吞吐
const BASE = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';

// 金额一律以"分"传输（后端 BIGINT 存分，见 AGENTS.md 代码约定 1）；按元定义、×FEN 转分发送
const FEN = 100;

async function login() {
  const res = await fetch(BASE + '/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'admin', password: 'admin123' }),
  });
  const j = await res.json();
  if (j.code !== 0) throw new Error('login failed: ' + JSON.stringify(j));
  return j.data.tokenValue;
}

async function api(path, { method = 'GET', token, body } = {}) {
  const res = await fetch(BASE + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  return res.json();
}

(async () => {
  const admin = await login();

  // ===== P1: 50 并发下单 =====
  console.log('[P1] 50 并发申购下单（全新幂等键）');
  const t0 = Date.now();
  const r1 = await Promise.all(Array.from({ length: 50 }, (_, i) =>
    api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 0, customerId: 3, productId: 3, amount: (2000 + i) * FEN, clientReqId: 'load-' + Date.now() + '-' + i } })));
  const ok1 = r1.filter(r => r.code === 0);
  const uniq = new Set(ok1.map(r => r.data.orderNo));
  const fails1 = r1.filter(r => r.code !== 0);
  fails1.slice(0, 3).forEach(r => console.log('  失败详情:', JSON.stringify(r).slice(0, 200)));
  console.log(`  结果: ${ok1.length}/50 成功，唯一单号 ${uniq.size}，耗时 ${Date.now() - t0}ms`);
  if (ok1.length !== 50 || uniq.size !== 50) { console.log('  P1 FAILED'); process.exit(1); }

  // ===== P2: 补单 + 到账 + 批量确认吞吐（150 单量级） =====
  console.log('\n[P2] 150 单批量确认吞吐（API 并发创建 → 补单 → 到账 → 批量确认）');
  const tSeed = Date.now();
  let seededOk = 0;
  for (let batch = 0; batch < 3; batch++) {
    const rs = await Promise.all(Array.from({ length: 50 }, (_, i) =>
      api('/trade/order/create', { method: 'POST', token: admin, body: { bizType: 0, customerId: 3, productId: 3, amount: (1000 + batch * 50 + i) * FEN, clientReqId: 'seed-' + Date.now() + '-' + batch + '-' + i } })));
    seededOk += rs.filter(r => r.code === 0).length;
  }
  console.log(`  API 播种 ${seededOk}/150 笔 SUBMIT 申购订单，耗时 ${Date.now() - tSeed}ms`);

  let ensured = 0;
  for (let i = 0; i < 3; i++) {
    const r = await api('/settlement/ensure-bills', { method: 'POST', token: admin });
    if (r.code !== 0) { console.log('  ensure-bills 异常:', JSON.stringify(r)); break; }
    ensured += Number(r.data || 0);
  }
  console.log('  缴款单补齐:', ensured);

  const tArrive = Date.now();
  let arrived = 0;
  for (;;) {
    const page = await api('/settlement/bill/page?bizType=0&status=PENDING&pageNo=1&pageSize=1', { token: admin });
    if (!page.data.list.length) break;
    const r = await api('/settlement/purchase/confirm-arrival?billId=' + page.data.list[0].id, { method: 'POST', token: admin });
    if (r.code !== 0) { console.log('  arrival 停止:', JSON.stringify(r)); break; }
    arrived++;
  }
  console.log(`  到账确认 ${arrived} 笔，耗时 ${Date.now() - tArrive}ms（${(arrived / ((Date.now() - tArrive) / 1000)).toFixed(0)} 笔/s）`);

  const tBatch = Date.now();
  let totalConfirmed = 0, totalFailed = 0, rounds = 0;
  for (;;) {
    const b = await api('/ta/batch-confirm', { method: 'POST', token: admin });
    if (b.code !== 0) { console.log('  batch 停止:', JSON.stringify(b)); break; }
    totalConfirmed += b.data.confirmedPurchase + b.data.confirmedRedeem;
    totalFailed += b.data.failed;
    rounds++;
    if (b.data.confirmedPurchase + b.data.registeredRecovered === 0) break;
    if (rounds > 20) break;
  }
  const batchMs = Date.now() - tBatch;
  console.log(`  批量确认 ${totalConfirmed} 笔（${rounds} 轮），失败 ${totalFailed}，耗时 ${batchMs}ms（吞吐 ≈ ${(totalConfirmed / (batchMs / 1000)).toFixed(0)} 笔/s）`);

  // ===== P3: 日终核对收口 =====
  const dc = await api('/ta/daily-check', { method: 'POST', token: admin });
  console.log('\n[P3] 日终核对:', dc.data.length === 0 ? '零差异 ✓' : JSON.stringify(dc.data).slice(0, 300));
  if (dc.data.length !== 0) process.exit(1);
  console.log('\n===== 压测完成 =====');
})();
