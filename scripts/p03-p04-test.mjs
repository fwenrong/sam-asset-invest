// Run against a running SAM server with MySQL + Redis initialized.
// Optional env vars for full RSA-SHA256 gateway & HMAC external TA verification:
//   SAM_TEST_CHANNEL_CODE (default 'icbc-direct' when RSA keys set, else 'cmb-direct')
//   SAM_TEST_RSA_PRIVATE_KEY / SAM_TEST_RSA_PUBLIC_KEY (Base64 PKCS8/X509 or PEM)
//   SAM_TA_EXTERNAL_SECRET (default '' -> skips HMAC header assertion when unset)
import assert from 'node:assert/strict';
import { createHmac, createPrivateKey, createPublicKey, createSign, createVerify, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { setTimeout as delay } from 'node:timers/promises';

const base = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';
const runId = randomUUID();

const rsaPrivateRaw = (process.env.SAM_TEST_RSA_PRIVATE_KEY || '').trim();
const rsaPublicRaw = (process.env.SAM_TEST_RSA_PUBLIC_KEY || '').trim();
const hasRsaKeys = rsaPrivateRaw.length > 0 && rsaPublicRaw.length > 0;
const channelCode = process.env.SAM_TEST_CHANNEL_CODE || (hasRsaKeys ? 'icbc-direct' : 'cmb-direct');
const taSecret = (process.env.SAM_TA_EXTERNAL_SECRET || '').trim();
const gatewaySecret = (process.env.SAM_TEST_WEBHOOK_SECRET || '').trim();

function toPem(raw, type) {
  if (raw.includes('BEGIN ')) return raw;
  const wrapped = raw.match(/.{1,64}/g)?.join('\n') || raw;
  return `-----BEGIN ${type}-----\n${wrapped}\n-----END ${type}-----`;
}

const rsaPublicKeyObj = hasRsaKeys ? createPublicKey(toPem(rsaPublicRaw, 'PUBLIC KEY')) : null;
const rsaPrivateKeyObj = hasRsaKeys ? createPrivateKey(toPem(rsaPrivateRaw, 'PRIVATE KEY')) : null;

const bankRequests = [];
const mockStatements = [];
const taRequests = [];
let mockTaOrderContext = null;

function verifyOutboundSig(headers, rawBody) {
  const ts = headers['x-sam-timestamp'] || '';
  const sig = headers['x-sam-signature'] || '';
  const canonical = `${ts}\n${rawBody}`;
  if (hasRsaKeys) {
    assert.ok(sig.startsWith('rsa2='), `Expected rsa2= signature header, got: ${sig}`);
    const verifier = createVerify('RSA-SHA256');
    verifier.update(canonical);
    assert.ok(verifier.verify(rsaPublicKeyObj, Buffer.from(sig.slice(5), 'base64')), 'Outbound RSA2 signature mismatch');
  } else if (gatewaySecret) {
    const expected = 'sha256=' + createHmac('sha256', gatewaySecret).update(canonical).digest('hex');
    assert.equal(sig, expected, 'Outbound HMAC signature mismatch');
  }
}

const mockBank = createServer(async (req, res) => {
  try {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const rawBody = Buffer.concat(chunks).toString('utf8');
    verifyOutboundSig(req.headers, rawBody);
    const body = rawBody ? JSON.parse(rawBody) : {};
    bankRequests.push({ url: req.url, headers: req.headers, body });

    res.setHeader('Content-Type', 'application/json');
    if (req.url === '/transfer') {
      const providerTxnNo = `EXT-BANK-${body.gatewayTxnNo}`;
      res.end(JSON.stringify({ status: 'PROCESSING', providerTxnNo, message: 'accepted async' }));
      return;
    }
    if (req.url === '/query') {
      res.end(JSON.stringify({ status: 'PROCESSING', providerTxnNo: `EXT-BANK-${body.gatewayTxnNo}` }));
      return;
    }
    if (req.url === '/statements') {
      res.end(JSON.stringify({ statementDate: body.statementDate, rows: mockStatements }));
      return;
    }
    res.writeHead(404).end(JSON.stringify({ error: 'not found' }));
  } catch (err) {
    console.error('[mockBank error]', err);
    if (!res.headersSent) res.writeHead(500, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ error: String(err.message || err) }));
  }
});

const mockExternalTa = createServer(async (req, res) => {
  try {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const rawBody = Buffer.concat(chunks).toString('utf8');
    if (taSecret) {
      const ts = req.headers['x-sam-timestamp'] || '';
      const sig = req.headers['x-sam-signature'] || '';
      const expected = 'sha256=' + createHmac('sha256', taSecret).update(`${ts}\n${rawBody}`).digest('hex');
      assert.equal(sig, expected, 'External TA HMAC signature mismatch');
    }
    const body = JSON.parse(rawBody);
    taRequests.push(body);
    assert.ok(req.url === '/ofd/apply', `Unexpected external TA URL: ${req.url}`);
    assert.ok(mockTaOrderContext, 'mockTaOrderContext must be set before dispatch');
    assert.ok(body.content.includes(mockTaOrderContext.orderNo), 'Dispatched OFD 01 must include orderNo');

    const { orderNo, confirmShares, confirmAmount, nav, fee, applyDate } = mockTaOrderContext;
    const confirmContent = [
      'OFDCFDAT',
      applyDate.replaceAll('-', ''),
      [orderNo, confirmShares, confirmAmount, nav, fee, '0000', applyDate].join('|'),
      'OFDCFEND',
    ].join('\n');

    res.setHeader('Content-Type', 'application/json');
    res.end(JSON.stringify({
      accepted: true,
      extBatchRef: `EXT-TA-${runId.slice(0, 8)}`,
      confirmContent,
    }));
  } catch (err) {
    console.error('[mockExternalTa error]', err);
    if (!res.headersSent) res.writeHead(500, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ error: String(err.message || err) }));
  }
});

let token;
async function rawFetch(path, body, method = body === undefined ? 'GET' : 'POST', extraHeaders = {}) {
  const res = await fetch(base + path, {
    method,
    signal: AbortSignal.timeout(15000),
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...extraHeaders,
    },
    body: body === undefined ? undefined : (typeof body === 'string' ? body : JSON.stringify(body)),
  });
  const text = await res.text();
  return { status: res.status, headers: res.headers, text, json: safeJson(text) };
}

function safeJson(text) {
  try { return JSON.parse(text); } catch { return null; }
}

async function api(path, body, method, extraHeaders) {
  const res = await rawFetch(path, body, method, extraHeaders);
  return { ...res, data: res.json };
}

async function ok(path, body, method, extraHeaders) {
  const res = await rawFetch(path, body, method, extraHeaders);
  assert.ok(res.json, `${path}: non-JSON response HTTP ${res.status}: ${res.text.slice(0, 200)}`);
  assert.equal(res.json.code, 0, `${path}: ${res.json.msg}`);
  return res.json.data;
}

function signWebhookPayload(rawBody, ts) {
  const canonical = `${ts}\n${rawBody}`;
  if (hasRsaKeys) {
    const signer = createSign('RSA-SHA256');
    signer.update(canonical);
    return 'rsa2=' + signer.sign(rsaPrivateKeyObj).toString('base64');
  }
  const secret = gatewaySecret || 'sam-sandbox-mock-secret';
  return 'sha256=' + createHmac('sha256', secret).update(canonical).digest('hex');
}

function roundHalfUpFen(num, den) {
  return Math.round(num / den);
}

try {
  mockBank.listen(0, '127.0.0.1');
  mockExternalTa.listen(0, '127.0.0.1');
  await Promise.all([once(mockBank, 'listening'), once(mockExternalTa, 'listening')]);

  // 1. Login + X-Trace-Id check
  const customTraceId = `trace-p04-${runId.slice(0, 8)}`;
  const loginRes = await rawFetch('/auth/login', { username: 'admin', password: 'admin123' }, 'POST', { 'X-Trace-Id': customTraceId });
  assert.equal(loginRes.json.code, 0, `login failed: ${loginRes.text}`);
  assert.equal(loginRes.headers.get('x-trace-id'), customTraceId, 'X-Trace-Id should echo custom request header');
  token = loginRes.json.data.tokenValue;

  const autoTraceRes = await rawFetch('/system/calendar/trade-info', undefined, 'GET');
  assert.ok(autoTraceRes.headers.get('x-trace-id'), 'Response must include generated X-Trace-Id header');
  const calendar = autoTraceRes.json.data;
  if (!calendar.tradingDay) {
    await ok('/system/calendar/update-day', { calDate: calendar.baseDate, isTrading: 1, remark: 'P0-3/4 test fixture' }, 'PUT');
  }
  console.log('PASS traceId filter propagation and echo');

  // 2. Actuator health & Prometheus gauges (P0-4)
  const healthRes = await rawFetch('/actuator/health', undefined, 'GET');
  assert.equal(healthRes.status, 200, `/actuator/health status=${healthRes.status}: ${healthRes.text}`);
  assert.equal(healthRes.json.status, 'UP');
  const samHealth = healthRes.json.components?.samBusiness || healthRes.json.components?.samBusinessHealthIndicator;
  assert.ok(samHealth && samHealth.status === 'UP', `samBusiness HealthIndicator missing or not UP: ${healthRes.text}`);

  const promRes = await rawFetch('/actuator/prometheus', undefined, 'GET');
  assert.equal(promRes.status, 200, `/actuator/prometheus status=${promRes.status}`);
  for (const metric of [
    'sam_approval_pending',
    'sam_gateway_processing',
    'sam_reconcile_discrepancies_open',
    'sam_trade_orders_active',
  ]) {
    assert.ok(promRes.text.includes(metric), `Prometheus scrape missing metric ${metric}`);
  }
  console.log('PASS Actuator health probe & Prometheus business gauges');

  // 3. Risk evidence snapshot on order creation (P0-4)
  const prodDetail = await ok('/product/detail?id=3');
  let navVal = 1.25;
  const orderAmountFen = 100000;
  const order = await ok('/trade/order/create', {
    bizType: 0,
    customerId: 3,
    productId: 3,
    amount: orderAmountFen,
    clientReqId: `p0304-${runId}`,
  });
  const date = order.applyDate;
  const navAdd = await api('/product/nav', { productId: 3, navDate: date, nav: navVal });
  if (navAdd.data.code === 1004000003) {
    const refreshedProd = await ok('/product/detail?id=3');
    const foundNav = refreshedProd.navHistory?.find((n) => n.navDate === date);
    navVal = Number(foundNav?.nav ?? refreshedProd.nav ?? navVal);
  } else {
    assert.equal(navAdd.data.code, 0, `/product/nav: ${navAdd.data.msg}`);
  }

  const orderDetail = await ok(`/trade/order/detail?id=${order.id}`);
  assert.ok(orderDetail.riskEvidenceJson, 'trade_order.riskEvidenceJson must be persisted');
  const riskEvidence = JSON.parse(orderDetail.riskEvidenceJson);
  assert.ok('customerRiskLevel' in riskEvidence && 'productRiskLevel' in riskEvidence, 'riskEvidenceJson missing risk levels');
  assert.ok('capturedAt' in riskEvidence, 'riskEvidenceJson missing capturedAt');
  console.log('PASS order riskEvidenceJson snapshot persisted');

  // 4. Bank Gateway Direct Integration: RSA2 / HMAC + Nonce Anti-Replay + Statement Pull (P0-3)
  await ok('/settlement/gateway/channels', {
    channelCode,
    enabled: 1,
    signType: hasRsaKeys ? 'RSA_SHA256' : undefined,
    statementPath: '/statements',
    endpointUrl: `http://127.0.0.1:${mockBank.address().port}`,
  }, 'PUT');

  const readiness = await ok(`/settlement/gateway/readiness?channelCode=${channelCode}`);
  assert.equal(readiness.channelCode, channelCode);
  assert.equal(readiness.endpointConfigured, true);
  if (hasRsaKeys) {
    assert.equal(readiness.signType, 'RSA_SHA256');
    assert.equal(readiness.rsaPrivateKeyConfigured, true);
    assert.equal(readiness.rsaPublicKeyConfigured, true);
  }

  await ok('/settlement/ensure-bills', {});
  const bills = await ok(`/settlement/bill/page?bizType=0&keyword=${order.orderNo}`);
  const bill = bills.list.find((r) => r.orderId === order.id);
  assert.ok(bill, 'Expected purchase bill for new order');

  await ok(`/settlement/gateway/bill/withhold/${bill.id}?channelCode=${channelCode}`, {});
  let gateway;
  for (let attempt = 0; attempt < 25; attempt++) {
    const page = await ok(`/settlement/gateway/txns?channelCode=${channelCode}&keyword=${bill.billNo}`);
    assert.equal(Number(page.total), 1);
    [gateway] = page.list;
    if (gateway.status === 'PROCESSING' && bankRequests.some((r) => r.url === '/transfer' && r.body.gatewayTxnNo === gateway.gatewayTxnNo)) {
      break;
    }
    await delay(1000);
  }
  assert.equal(gateway?.status, 'PROCESSING', 'Mock direct bank must transition outbox to async PROCESSING');
  const gatewayTxnNo = gateway.gatewayTxnNo;
  assert.ok(bankRequests.some((r) => r.url === '/transfer' && r.body.gatewayTxnNo === gatewayTxnNo),
    'Mock bank did not receive signed /transfer request');

  // Prepare webhook payload
  const webhookPayload = JSON.stringify({
    gatewayTxnNo,
    providerTxnNo: `EXT-BANK-${gatewayTxnNo}`,
    status: 'SUCCESS',
  });
  const ts = String(Math.floor(Date.now() / 1000));
  const nonce = `nonce-${runId}`;

  // 4a. Reject tampered webhook signature
  const tamperedRes = await rawFetch(
    `/settlement/gateway/callback/${channelCode}`,
    webhookPayload,
    'POST',
    { 'X-Sam-Timestamp': ts, 'X-Sam-Signature': 'rsa2=invalidSignature==', 'X-Sam-Nonce': `bad-${nonce}` },
  );
  assert.equal(tamperedRes.json.code, 401, `Tampered webhook must return 401, got: ${tamperedRes.text}`);

  // 4b. Accept valid signed webhook
  const validSig = signWebhookPayload(webhookPayload, ts);
  const cbOk = await ok(
    `/settlement/gateway/callback/${channelCode}`,
    webhookPayload,
    'POST',
    { 'X-Sam-Timestamp': ts, 'X-Sam-Signature': validSig, 'X-Sam-Nonce': nonce },
  );
  assert.equal(cbOk.status, 'SUCCESS');

  // 4c. Reject replay with duplicate X-Sam-Nonce
  const replayRes = await rawFetch(
    `/settlement/gateway/callback/${channelCode}`,
    webhookPayload,
    'POST',
    { 'X-Sam-Timestamp': ts, 'X-Sam-Signature': validSig, 'X-Sam-Nonce': nonce },
  );
  assert.equal(replayRes.json.code, 401, `Duplicate nonce replay must be rejected with 401, got: ${replayRes.text}`);

  assert.equal((await ok(`/trade/order/detail?id=${order.id}`)).status, 'PAID');

  // 4d. Pull bank statement via /statements and auto-reconcile
  mockStatements.push({
    bankTxnNo: `EXT-BANK-${gatewayTxnNo}`,
    direction: 'IN',
    amountFen: Number(bill.amount),
    ourAccountNo: bill.channelAccountNo || '',
    counterAccountNo: bill.bankAccountNo || '',
    counterName: bill.customerName || 'Tester',
    summary: `代扣清算 ${gatewayTxnNo} ${bill.billNo}`,
    txnTime: `${date} 14:30:00`,
  });
  const pullRes = await ok(`/settlement/gateway/statements/pull?channelCode=${channelCode}&statementDate=${date}`, {});
  assert.equal(pullRes.source, 'GATEWAY_PULL');
  assert.ok(Number(pullRes.matchedCount) >= 1, `Expected statement pull to match >= 1, got ${JSON.stringify(pullRes)}`);
  console.log(`PASS bank direct gateway (${hasRsaKeys ? 'RSA-SHA256' : 'HMAC-SHA256'}), nonce anti-replay & statement pull`);

  // 5. External TA OFD 01->02 Closed Loop Dispatch + 03 Dividend + 04 Holding Reconcile (P0-3)
  const feeRate = Number(orderDetail.appliedFeeRate ?? prodDetail.feePurchase ?? 0);
  const netAmountFen = feeRate > 0 ? roundHalfUpFen(orderAmountFen, 1 + feeRate) : orderAmountFen;
  const feeFen = orderAmountFen - netAmountFen;
  const confirmShares = (Math.round((netAmountFen / navVal) + Number.EPSILON) / 100).toFixed(2);
  mockTaOrderContext = {
    orderNo: order.orderNo,
    confirmShares,
    confirmAmount: orderAmountFen,
    nav: String(navVal),
    fee: feeFen,
    applyDate: date,
  };

  const mockTaUrl = `http://127.0.0.1:${mockExternalTa.address().port}`;
  const dispatchRes = await ok(`/ta/ofd/dispatch?tradeDate=${date}&endpoint=${encodeURIComponent(mockTaUrl)}`, {});
  assert.equal(dispatchRes.accepted, true);
  assert.equal(dispatchRes.autoImportedConfirm, true);
  assert.equal(dispatchRes.importResult?.failedCount, 0, `OFD 02 auto-import failed: ${JSON.stringify(dispatchRes)}`);
  assert.ok(dispatchRes.importResult?.successCount >= 1);
  assert.equal((await ok(`/trade/order/detail?id=${order.id}`)).status, 'REGISTERED');

  const divOfd = await ok(`/ta/ofd/export-dividend?dividendDate=${date}`, {});
  assert.ok(divOfd.content.startsWith('OFDCFDAT') && divOfd.content.includes('OFDCFEND'));

  // Holding OFD 04 reconciliation: first verify matched, then verify mismatch detection
  const hPage = await ok(`/holding/page?customerId=3&productId=3&pageNo=1&pageSize=10`);
  const holdingRow = hPage.list.find((h) => Number(h.productId) === 3);
  assert.ok(holdingRow, 'Expected holding row after OFD registration');
  const recMatch = await ok('/ta/ofd/reconcile-holding', {
    fileName: `OFD_04_MATCH_${runId.slice(0, 6)}.txt`,
    content: `OFDCFDAT\n${date.replaceAll('-', '')}\n3|${holdingRow.productCode}|${holdingRow.shares}\nOFDCFEND\n`,
  });
  assert.equal(recMatch.matchedCount, 1);
  assert.equal(recMatch.mismatchCount, 0);

  const recMismatch = await ok('/ta/ofd/reconcile-holding', {
    fileName: `OFD_04_DIFF_${runId.slice(0, 6)}.txt`,
    content: `OFDCFDAT\n${date.replaceAll('-', '')}\n3|${holdingRow.productCode}|${(Number(holdingRow.shares) + 12.34).toFixed(4)}\nOFDCFEND\n`,
  });
  assert.equal(recMismatch.mismatchCount, 1);
  console.log('PASS External TA OFD 01->02 closed-loop dispatch, 03 dividend export & 04 holding reconcile');

  // 6. Daily Holding Snapshot EOD Step + Scoped Query/Summary (P0-3)
  const snapEod = await ok(`/ta/eod/run-step?stepCode=HOLDING_SNAPSHOT&bizDate=${date}`, {});
  assert.equal(snapEod.status, 'SUCCESS', `HOLDING_SNAPSHOT failed: ${JSON.stringify(snapEod)}`);

  const snapPage = await ok(`/holding/snapshot/page?snapshotDate=${date}&customerId=3&pageNo=1&pageSize=20`);
  assert.ok(Number(snapPage.total) >= 1, 'Expected >=1 daily holding snapshot row');
  const snapSummary = await ok(`/holding/snapshot/summary?snapshotDate=${date}`);
  assert.ok(Number(snapSummary.rowCount) >= 1 && Number(snapSummary.totalMarketValue) > 0,
    `Unexpected snapshot summary: ${JSON.stringify(snapSummary)}`);
  console.log('PASS Daily holding snapshot EOD step, query and summary');
} finally {
  mockBank.closeAllConnections();
  mockBank.close();
  mockExternalTa.closeAllConnections();
  mockExternalTa.close();
}
