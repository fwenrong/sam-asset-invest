// Run against an isolated demo database on a trading day before the configured cutoff.
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

const base = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';
const runId = randomUUID();
const channelCode = 'cmb-direct';
const submissions = new Map();
const bank = createServer(async (request, response) => {
  const chunks = [];
  for await (const chunk of request) chunks.push(chunk);
  const body = JSON.parse(Buffer.concat(chunks));
  const number = body.gatewayTxnNo;
  if (request.url === '/transfer') {
    const previous = submissions.get(number);
    submissions.set(number, { key: request.headers['idempotency-key'], count: (previous?.count || 0) + 1 });
    // Simulate acceptance followed by a disconnected HTTP response.
    response.destroy();
    return;
  }
  if (request.url === '/query') {
    response.setHeader('Content-Type', 'application/json');
    response.end(JSON.stringify(submissions.has(number)
      ? { status: 'SUCCESS', providerTxnNo: `P0-${number}` }
      : { status: 'NOT_FOUND' }));
    return;
  }
  response.writeHead(404).end();
});

let token;
async function api(path, body, method = body === undefined ? 'GET' : 'POST') {
  const response = await fetch(base + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return response.json();
}

async function ok(path, body, method) {
  const result = await api(path, body, method);
  assert.equal(result.code, 0, `${path}: ${result.msg}`);
  return result.data;
}

try {
  bank.listen(0, '127.0.0.1');
  await once(bank, 'listening');
  token = (await ok('/auth/login', { username: 'admin', password: 'admin123' })).tokenValue;
  const calendar = await ok('/system/calendar/trade-info');
  if (!calendar.tradingDay) {
    await ok('/system/calendar/update-day', { calDate: calendar.baseDate, isTrading: 1, remark: 'P0 test fixture' }, 'PUT');
  }
  await ok('/settlement/gateway/channels', { channelCode, enabled: 1,
    endpointUrl: `http://127.0.0.1:${bank.address().port}` }, 'PUT');
  const order = await ok('/trade/order/create', {
    bizType: 0, customerId: 3, productId: 3, amount: 123400, clientReqId: `p0-${runId}`,
  });
  const date = order.applyDate;
  await ok('/settlement/ensure-bills', {});
  const bills = await ok(`/settlement/bill/page?bizType=0&keyword=${order.orderNo}`);
  const bill = bills.list.find(row => row.orderId === order.id);
  assert.ok(bill, 'Expected a purchase bill');
  const path = `/settlement/gateway/bill/withhold/${bill.id}?channelCode=${channelCode}`;
  await Promise.all(Array.from({ length: 8 }, () => ok(path, {})));

  let gateway;
  for (let attempt = 0; attempt < 30; attempt++) {
    const page = await ok(`/settlement/gateway/txns?channelCode=${channelCode}&keyword=${bill.billNo}`);
    assert.equal(Number(page.total), 1);
    [gateway] = page.list;
    if (gateway.status === 'SUCCESS') break;
    await delay(1000);
  }
  assert.equal(gateway.status, 'SUCCESS');
  assert.deepEqual(submissions.get(gateway.gatewayTxnNo), { key: gateway.gatewayTxnNo, count: 1 });
  assert.equal((await ok(`/trade/order/detail?id=${order.id}`)).status, 'PAID');
  console.log('PASS concurrent debit and recovery after the bank response disconnects');

  const confirmPath = `/ta/confirm?orderId=${order.id}`;
  const missing = await api(confirmPath, {});
  assert.equal(missing.code, 1008000001);
  await ok('/product/nav', { productId: 3, navDate: date, nav: 1.25 });
  const reportPath = '/ta/ofd/import-confirm';
  const badReport = await ok(reportPath, { content: `${order.orderNo}|1|123400|9|0|0000|${date}` });
  assert.equal(badReport.failedCount, 1);
  assert.equal((await ok(`/trade/order/detail?id=${order.id}`)).status, 'PAID');
  const confirmed = await ok(confirmPath, {});
  assert.ok(confirmed.productNavId);
  const line = [order.orderNo, confirmed.confirmShares, confirmed.confirmAmount, confirmed.nav,
    confirmed.fee, '0000', date].join('|');
  for (let attempt = 0; attempt < 2; attempt++) {
    assert.equal((await ok(reportPath, { content: line })).successCount, 1);
  }
  assert.equal((await ok(`/trade/order/detail?id=${order.id}`)).status, 'REGISTERED');
  console.log('PASS missing official NAV, mismatched OFD rollback and duplicate OFD registration');

  const matched = await ok('/settlement/reconcile/import', { statementDate: date, items: [{
    bankTxnNo: `P0-${gateway.gatewayTxnNo}`, summary: gateway.gatewayTxnNo,
    direction: 0, bankAmount: Number(bill.amount),
  }] });
  assert.equal(matched.matchedCount, 1);
  const statement = { statementDate: date,
    items: [{ bankTxnNo: `P0-${runId}`, direction: 0, bankAmount: 417, ourAccountNo: 'p0-unmatched' }] };
  const imports = await Promise.all([ok('/settlement/reconcile/import', statement),
    ok('/settlement/reconcile/import', statement)]);
  assert.equal(imports.reduce((sum, entry) => sum + entry.importedCount, 0), 1);
  assert.equal(imports.reduce((sum, entry) => sum + entry.duplicateCount, 0), 1);
  const conflict = await api('/settlement/reconcile/import', {
    ...statement, items: [{ ...statement.items[0], bankAmount: 418 }],
  });
  assert.equal(conflict.code, 409);
  const bankCheck = await ok(`/settlement/reconcile/run?statementDate=${date}`, {});
  assert.equal(Number(bankCheck.fundLedgerDifferences), 0);
  const reconciliation = await ok(`/ta/eod/run-step?stepCode=AUTO_RECONCILE&bizDate=${date}`, {});
  assert.equal(reconciliation.status, 'PARTIAL');
  assert.ok(reconciliation.failedCount > 0);
  const secondRun = await ok(`/ta/eod/run-step?stepCode=AUTO_RECONCILE&bizDate=${date}`, {});
  assert.equal(secondRun.failedCount, reconciliation.failedCount);
  console.log('PASS statement replay and repeatable end-of-day discrepancy counts');
} finally {
  bank.closeAllConnections();
  bank.close();
}
