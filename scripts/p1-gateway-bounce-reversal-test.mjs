import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { createSign, createHmac, randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

const base = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';
const privB64 = process.env.SAM_TEST_RSA_PRIVATE_KEY || '';
const runId = randomUUID();

assert.ok(privB64, 'SAM_TEST_RSA_PRIVATE_KEY must be provided');
const rsaPrivateKeyPem = `-----BEGIN PRIVATE KEY-----\n${privB64.match(/.{1,64}/g).join('\n')}\n-----END PRIVATE KEY-----`;

let token;
async function api(path, body, method = body === undefined ? 'GET' : 'POST', headers = {}) {
  const res = await fetch(base + path, {
    method,
    signal: AbortSignal.timeout(15000),
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...headers,
    },
    body: body === undefined ? undefined : (typeof body === 'string' ? body : JSON.stringify(body)),
  });
  const text = await res.text();
  return { status: res.status, text, json: JSON.parse(text) };
}

async function ok(path, body, method, headers) {
  const res = await api(path, body, method, headers);
  assert.equal(res.json.code, 0, `${path} failed: ${res.text}`);
  return res.json.data;
}

function signSortedParamsRsa2(params) {
  const keys = Object.keys(params)
    .filter((k) => params[k] != null && String(params[k]) !== '' && k !== 'sign' && k !== 'sign_type')
    .sort();
  const canonical = keys.map((k) => `${k}=${params[k]}`).join('&');
  const signer = createSign('RSA-SHA256');
  signer.update(canonical);
  return signer.sign(rsaPrivateKeyPem, 'base64');
}

const icbcRequests = [];
const alipayRequests = [];
const unionpayRequests = [];

const mockIcbcServer = createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = Buffer.concat(chunks).toString('utf8');
  icbcRequests.push({ url: req.url, body });
  const fSeq = (body.match(/<fSeqno>(.*?)<\/fSeqno>/) || [])[1] || '';
  res.setHeader('Content-Type', 'application/xml; charset=UTF-8');
  if (body.includes('<TransCode>QPAYENT</TransCode>')) {
    res.end(`<CMS><eb><pub><RetCode>0</RetCode></pub><out><SerialNo>ICBC-${fSeq}</SerialNo><Result>2</Result></out></eb></CMS>`);
    return;
  }
  res.end(`<CMS><eb><pub><RetCode>0</RetCode></pub><out><SerialNo>ICBC-${fSeq}</SerialNo><Result>2</Result></out></eb></CMS>`);
});

const mockAlipayServer = createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = Buffer.concat(chunks).toString('utf8');
  const form = new URLSearchParams(body);
  alipayRequests.push({ url: req.url, params: Object.fromEntries(form.entries()) });
  const biz = JSON.parse(form.get('biz_content') || '{}');
  res.setHeader('Content-Type', 'application/json');
  if (form.get('method') === 'alipay.fund.trans.common.query') {
    res.end(JSON.stringify({
      alipay_fund_trans_common_query_response: {
        code: '10000',
        status: 'DEALING',
        order_id: `ALI-${biz.out_biz_no}`,
      },
    }));
    return;
  }
  res.end(JSON.stringify({
    alipay_fund_trans_uni_transfer_response: {
      code: '10000',
      status: 'DEALING',
      order_id: `ALI-${biz.out_biz_no}`,
    },
  }));
});

const mockUnionPayServer = createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = JSON.parse(Buffer.concat(chunks).toString('utf8'));
  unionpayRequests.push(body);
  res.setHeader('Content-Type', 'application/json');
  res.end(JSON.stringify({ respCode: '00', traceNo: `UP-${runId.slice(0, 8)}` }));
});

try {
  mockIcbcServer.listen(0, '127.0.0.1');
  mockAlipayServer.listen(0, '127.0.0.1');
  mockUnionPayServer.listen(0, '127.0.0.1');
  await Promise.all([
    once(mockIcbcServer, 'listening'),
    once(mockAlipayServer, 'listening'),
    once(mockUnionPayServer, 'listening'),
  ]);

  token = (await ok('/auth/login', { username: 'admin', password: 'admin123' })).tokenValue;
  const cal = await ok('/system/calendar/trade-info');
  const bizDate = cal.baseDate;
  if (!cal.tradingDay) {
    await ok('/system/calendar/update-day', { calDate: bizDate, isTrading: 1, remark: 'P1-6 fixture' }, 'PUT');
  }

  // 1. Real protocol channel setup + Probe + UNIONPAY_VERIFY4 AES-GCM 4-factor auth
  await ok('/settlement/gateway/channels', {
    channelCode: 'icbc-direct',
    providerType: 'ICBC_H2H',
    enabled: 1,
    asyncMode: 1,
    endpointUrl: `http://127.0.0.1:${mockIcbcServer.address().port}`,
  }, 'PUT');
  const icbcProbe = await ok('/settlement/gateway/probe?channelCode=icbc-direct', {});
  assert.equal(icbcProbe.providerType, 'ICBC_H2H');
  assert.equal(icbcProbe.adapterRegistered, true);
  assert.equal(icbcProbe.protocolReady, true);
  assert.equal(icbcProbe.submissionValidated, true);

  await ok('/settlement/gateway/channels', {
    channelCode: 'alipay-gateway',
    providerType: 'ALIPAY_ENT',
    signType: 'RSA2',
    enabled: 1,
    asyncMode: 1,
    endpointUrl: `http://127.0.0.1:${mockAlipayServer.address().port}`,
  }, 'PUT');

  await ok('/settlement/gateway/channels', {
    channelCode: 'unionpay-verify4',
    providerType: 'UNIONPAY_VERIFY4',
    enabled: 1,
    endpointUrl: `http://127.0.0.1:${mockUnionPayServer.address().port}`,
  }, 'PUT');

  const custPage = await ok('/customer/page?pageNo=1&pageSize=10');
  const cust3 = custPage.list.find((c) => Number(c.id) === 3) || custPage.list[0];
  const custDetail = await ok(`/customer/detail?id=${cust3.id}`);
  const fundAcc = custDetail.fundAccounts[0];
  assert.ok(fundAcc, 'Customer 3 must have a fund account');

  // Ensure sufficient balance on customer 3 fund account
  await ok('/customer/fund-account/recharge', {
    accountId: fundAcc.id,
    amount: 500000,
    remark: 'P1-6 test top-up',
  });

  const v4 = await ok('/customer/bank-card/verify', {
    accountId: fundAcc.id,
    channelCode: 'unionpay-verify4',
    accountName: fundAcc.bankAccountName || custDetail.name,
    idNo: custDetail.certNo,
    bankAccountNo: fundAcc.bankAccountNo,
    mobile: '13800138000',
  });
  assert.equal(v4.passed, true);
  assert.equal(unionpayRequests.length, 1);
  assert.equal(unionpayRequests[0].encryptMode, 'AES_256_GCM');
  assert.ok(!JSON.stringify(unionpayRequests[0]).includes(custDetail.certNo), 'ID number must be AES-GCM encrypted');
  console.log('PASS real ICBC_H2H / ALIPAY_ENT / UNIONPAY_VERIFY4 protocol adapters & AES-GCM verification');

  const suffix4 = runId.replaceAll('-', '').replaceAll(/[a-f]/g, '7').slice(0, 4);
  const p16ProdId = await ok('/product/create', {
    productCode: `96${suffix4}`,
    name: `跨日退票冲正测试_${suffix4}`,
    shortName: `退票测试${suffix4}`,
    type: 2,
    shareClass: 'A',
    riskLevel: 'R3',
    nav: 1.25,
    feePurchase: 0,
    feeRedeem: 0,
    feeManagement: 0.015,
    feeCustodian: 0.002,
    raiseBankName: '招商银行上海分行',
    raiseBankAccountNo: `62229600${suffix4}`,
    raiseBankAccountName: 'P16测试募集户',
    productBankName: '工商银行北京分行',
    productBankAccountNo: `62229601${suffix4}`,
    productBankAccountName: 'P16测试产品专户',
    status: 0,
  });

  // Seed official NAV and ensure enough holding for customer 3 on dedicated p16ProdId
  await ok('/product/nav', { productId: p16ProdId, navDate: bizDate, nav: 1.25 });
  const buy = await ok('/trade/order/create', {
    bizType: 0,
    customerId: cust3.id,
    productId: p16ProdId,
    amount: 500000,
    clientReqId: `p16-buy-${runId}`,
  });
  await ok('/settlement/ensure-bills', {});
  const buyBills = await ok(`/settlement/bill/page?bizType=0&keyword=${buy.orderNo}`);
  const buyBill = buyBills.list.find((b) => b.orderId === buy.id);
  await ok(`/settlement/purchase/confirm-arrival?billId=${buyBill.id}`, {});
  await ok(`/ta/confirm?orderId=${buy.id}`, {});
  await ok(`/ta/register?orderId=${buy.id}`, {});

  // Helper to get current customer balance
  const getCustBal = async () => {
    const d = await ok(`/customer/detail?id=${cust3.id}`);
    return Number(d.fundAccounts[0].balance);
  };

  // 2. Scenario A: Payout COMPLETED via ALIPAY_ENT Form RSA2 callback, then Cross-Day Late BOUNCED callback
  const redeem1 = await ok('/trade/order/create', {
    bizType: 1,
    customerId: cust3.id,
    productId: p16ProdId,
    redeemMode: 1,
    redeemShares: 100,
    clientReqId: `p16-red1-${runId}`,
  });
  await ok(`/ta/confirm?orderId=${redeem1.id}`, {});
  const r1Bills = await ok(`/settlement/bill/page?bizType=1&keyword=${redeem1.orderNo}`);
  const bill1 = r1Bills.list.find((b) => b.orderId === redeem1.id);
  assert.ok(bill1, 'Expected FK bill for redeem1');
  const balBefore1 = await getCustBal();

  await ok(`/settlement/redeem/transfer?billId=${bill1.id}&channelCode=alipay-gateway`, {});
  let gwTxn1;
  for (let i = 0; i < 20; i++) {
    const txPage = await ok(`/settlement/gateway/txns?channelCode=alipay-gateway&keyword=${bill1.billNo}`);
    if (txPage.list.length > 0 && txPage.list[0].status === 'PROCESSING') {
      gwTxn1 = txPage.list[0];
      break;
    }
    await delay(1000);
  }
  assert.ok(gwTxn1 && gwTxn1.status === 'PROCESSING', 'Expected ALIPAY_ENT gateway txn in PROCESSING');
  assert.ok(alipayRequests.some((r) => r.params.method === 'alipay.fund.trans.uni.transfer' && r.params.sign), 'Missing signed Alipay OpenAPI form request');

  // Step A1: Signed Alipay Form callback -> SUCCESS (Bill becomes COMPLETED, customer balance credited)
  const formOkParams = {
    notify_id: `ali-ok-${runId}`,
    out_biz_no: gwTxn1.gatewayTxnNo,
    order_id: `ALI-${gwTxn1.gatewayTxnNo}`,
    status: 'SUCCESS',
    sign_type: 'RSA2',
  };
  formOkParams.sign = signSortedParamsRsa2(formOkParams);
  const cbSuccess = await api('/settlement/gateway/callback/alipay-gateway',
    new URLSearchParams(formOkParams).toString(), 'POST',
    { 'Content-Type': 'application/x-www-form-urlencoded' });
  assert.equal(cbSuccess.json.code, 0, `Alipay callback SUCCESS failed: ${cbSuccess.text}`);
  assert.equal((await ok(`/settlement/bill/page?bizType=1&keyword=${bill1.billNo}`)).list[0].status, 'COMPLETED');
  assert.equal((await ok(`/trade/order/detail?id=${redeem1.id}`)).status, 'COMPLETED');
  assert.equal(await getCustBal(), balBefore1 + Number(bill1.amount));

  // Step A2: Cross-day late BOUNCED callback on SUCCESS gateway txn -> FULL AUTO-REVERSAL!
  const formBounceParams = {
    notify_id: `ali-bounce-${runId}`,
    out_biz_no: gwTxn1.gatewayTxnNo,
    order_id: `ALI-${gwTxn1.gatewayTxnNo}`,
    status: 'REFUND',
    fail_reason: '收款卡状态异常跨日退汇',
    sign_type: 'RSA2',
  };
  formBounceParams.sign = signSortedParamsRsa2(formBounceParams);
  const cbBounce = await api('/settlement/gateway/callback/alipay-gateway',
    new URLSearchParams(formBounceParams).toString(), 'POST',
    { 'Content-Type': 'application/x-www-form-urlencoded' });
  assert.equal(cbBounce.json.code, 0, `Cross-day bounce callback failed: ${cbBounce.text}`);
  assert.equal(cbBounce.json.data.status, 'BOUNCED');

  const bill1AfterBounce = (await ok(`/settlement/bill/page?bizType=1&keyword=${bill1.billNo}`)).list[0];
  assert.equal(bill1AfterBounce.status, 'PENDING');
  assert.equal(Number(bill1AfterBounce.bounceCount), 1);
  assert.ok(bill1AfterBounce.lastReversalNo?.startsWith('TP'));
  assert.equal((await ok(`/trade/order/detail?id=${redeem1.id}`)).status, 'CONFIRMED', 'Order must roll back COMPLETED -> CONFIRMED');
  assert.equal(await getCustBal(), balBefore1, 'Customer balance must be reversed on cross-day bounce');

  const revPage = await ok(`/settlement/bounce/page?keyword=${bill1.billNo}&pageNo=1&pageSize=10`);
  assert.equal(Number(revPage.total), 1);
  const rev1 = revPage.list[0];
  assert.equal(rev1.origBillStatus, 'COMPLETED');
  assert.equal(rev1.crossDayFlag, 1);
  assert.equal(rev1.orderRolledBack, 1);
  assert.ok(rev1.reversalBankTxnNo?.startsWith('TP-'));
  assert.ok(rev1.fundReversalTxnNo);

  const flowPage1 = await ok(`/settlement/flow/page?keyword=${rev1.reversalBankTxnNo}&pageNo=1&pageSize=10`);
  assert.equal(Number(flowPage1.total), 1);
  assert.equal(flowPage1.list[0].direction, 0);
  assert.equal(Number(flowPage1.list[0].amount), Number(bill1.amount));

  // Step A3: Re-pay bill1 cleanly after bounce -> COMPLETED again & fundLedgerDiffs remains 0
  await ok(`/settlement/redeem/transfer?billId=${bill1.id}&channelCode=mock`, {});
  assert.equal((await ok(`/settlement/bill/page?bizType=1&keyword=${bill1.billNo}`)).list[0].status, 'COMPLETED');
  assert.equal((await ok(`/trade/order/detail?id=${redeem1.id}`)).status, 'COMPLETED');
  assert.equal(await getCustBal(), balBefore1 + Number(bill1.amount));
  console.log('PASS COMPLETED cross-day gateway bounce -> bank flow reversal + fund clawback + order rollback + re-payout');

  // 3. Scenario B: Cross-day bounce detected automatically via T+1 Bank Statement Import (退票回流)
  const redeem2 = await ok('/trade/order/create', {
    bizType: 1,
    customerId: cust3.id,
    productId: p16ProdId,
    redeemMode: 1,
    redeemShares: 50,
    clientReqId: `p16-red2-${runId}`,
  });
  await ok(`/ta/confirm?orderId=${redeem2.id}`, {});
  const bill2 = (await ok(`/settlement/bill/page?bizType=1&keyword=${redeem2.orderNo}`)).list.find((b) => b.orderId === redeem2.id);
  const balBefore2 = await getCustBal();
  await ok(`/settlement/redeem/transfer?billId=${bill2.id}&channelCode=mock`, {});
  assert.equal((await ok(`/settlement/bill/page?bizType=1&keyword=${bill2.billNo}`)).list[0].status, 'COMPLETED');

  const stmtRes = await ok('/settlement/reconcile/import', {
    statementDate: bizDate,
    items: [{
      bankTxnNo: `RET-${runId.slice(0, 8)}`,
      direction: 0,
      bankAmount: Number(bill2.amount),
      ourAccountNo: bill2.channelAccountNo || '',
      counterAccountNo: bill2.bankAccountNo || '',
      summary: `跨日退票退汇 ${bill2.billNo} 原账号异常`,
    }],
  });
  assert.equal(stmtRes.matchedCount, 1);
  assert.equal((await ok(`/settlement/bill/page?bizType=1&keyword=${bill2.billNo}`)).list[0].status, 'PENDING');
  assert.equal((await ok(`/trade/order/detail?id=${redeem2.id}`)).status, 'CONFIRMED');
  assert.equal(await getCustBal(), balBefore2);
  // Re-transfer bill2 so all orders cleanly finish
  await ok(`/settlement/redeem/transfer?billId=${bill2.id}&channelCode=mock`, {});
  assert.equal((await ok(`/settlement/bill/page?bizType=1&keyword=${bill2.billNo}`)).list[0].status, 'COMPLETED');
  console.log('PASS T+1 bank statement bounce return auto-detection & reversal');

  // 4. Scenario C: Product Fee Payout (source_type=4) COMPLETED -> Manual Bounce Reversal -> Re-settle
  await ok(`/ta/fee-accrual/run?accrualDate=${bizDate}&productId=${p16ProdId}`, {});
  const settleFeeRes = await ok(`/ta/fee-accrual/settle?productId=${p16ProdId}&startDate=${bizDate}&endDate=${bizDate}`, {});
  assert.ok(settleFeeRes.billCount >= 1 && settleFeeRes.bills?.length >= 1, `Expected fee bill, got ${JSON.stringify(settleFeeRes)}`);
  const feeBillId = settleFeeRes.bills[0].billId;
  const feeBillNo = settleFeeRes.bills[0].billNo;
  await ok(`/settlement/redeem/transfer?billId=${feeBillId}&channelCode=mock`, {});
  assert.equal((await ok(`/settlement/bill/page?bizType=1&keyword=${feeBillNo}`)).list[0].status, 'COMPLETED');

  const feeRev = await ok(`/settlement/bill/bounce-reverse?billId=${feeBillId}&reason=${encodeURIComponent('管理人专户收款账户变更退票')}`, {});
  assert.equal(feeRev.feeRolledBack, 1);
  assert.equal(feeRev.status, 'COMPLETED');
  const feeRowsAfterBounce = await ok(`/ta/fee-accrual/page?productId=${p16ProdId}&accrualDate=${bizDate}`);
  const linkedFee = feeRowsAfterBounce.list.find((r) => r.settlementBillNo === feeBillNo);
  assert.equal(linkedFee.status, 'PAYING', 'Product fee accrual must roll back SETTLED -> PAYING on bounce');

  await ok(`/settlement/redeem/transfer?billId=${feeBillId}&channelCode=mock`, {});
  const feeRowsAfterReSettle = await ok(`/ta/fee-accrual/page?productId=${p16ProdId}&accrualDate=${bizDate}`);
  assert.equal(feeRowsAfterReSettle.list.find((r) => r.settlementBillNo === feeBillNo).status, 'SETTLED');
  console.log('PASS product fee payout bounce -> fee accrual rollback PAYING -> re-settle SETTLED');

  // 5. Final End-of-Day Reconciliation zero fund-ledger diff check
  const recon = await ok(`/settlement/reconcile/run?statementDate=${bizDate}`, {});
  assert.equal(Number(recon.fundLedgerDifferences), 0, `Expected 0 fundLedgerDifferences after bounce reversals, got ${JSON.stringify(recon)}`);
  console.log('PASS end-of-day fundLedgerDifferences === 0 after cross-day bounce reversals');
} finally {
  // Restore HTTP_REST defaults so subsequent scripts see baseline providerType
  try {
    await api('/settlement/gateway/channels', { channelCode: 'icbc-direct', providerType: 'HTTP_REST' }, 'PUT');
    await api('/settlement/gateway/channels', { channelCode: 'alipay-gateway', providerType: 'HTTP_REST', signType: 'HMAC_SHA256' }, 'PUT');
  } catch {}
  mockIcbcServer.closeAllConnections();
  mockIcbcServer.close();
  mockAlipayServer.closeAllConnections();
  mockAlipayServer.close();
  mockUnionPayServer.closeAllConnections();
  mockUnionPayServer.close();
}
