// End-to-end verification for P1 features:
// 1. SSE real-time push & cursor replay (/realtime/stream, /realtime/pull)
// 2. Operational risk rule versioning, multi-dim blacklist & immutable SHA-256 evidence (/risk-control/**)
// 3. Intraday anomaly monitor, alert ack/resolve, HMAC-signed webhook & export audit center (/monitor/**, /alert/**, /export/**)
import assert from 'node:assert/strict';
import { createHmac, randomBytes, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';

const base = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';
const runId = randomUUID();
const webhookSecret = (process.env.SAM_ALERT_WEBHOOK_SECRET || '').trim();

const receivedWebhooks = [];
const mockWebhook = createServer(async (req, res) => {
  try {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const rawBody = Buffer.concat(chunks).toString('utf8');
    if (webhookSecret) {
      const ts = req.headers['x-sam-timestamp'] || '';
      const sig = req.headers['x-sam-signature'] || '';
      const expected = 'sha256=' + createHmac('sha256', webhookSecret).update(`${ts}\n${rawBody}`).digest('hex');
      assert.equal(sig, expected, `Alert webhook signature mismatch: got ${sig}`);
    }
    assert.equal(req.headers['x-sam-event'], 'ALERT');
    receivedWebhooks.push(JSON.parse(rawBody));
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ received: true }));
  } catch (err) {
    console.error('[mockWebhook error]', err);
    if (!res.headersSent) res.writeHead(500);
    res.end(String(err));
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
  const buf = Buffer.from(await res.arrayBuffer());
  const text = buf.toString('utf8');
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { status: res.status, headers: res.headers, buf, text, json };
}

async function ok(path, body, method) {
  const res = await rawFetch(path, body, method);
  assert.ok(res.json, `${path}: non-JSON HTTP ${res.status}: ${res.text.slice(0, 200)}`);
  assert.equal(res.json.code, 0, `${path}: ${res.json.msg}`);
  return res.json.data;
}

async function openSseReader(afterId) {
  const ac = new AbortController();
  const qs = afterId !== undefined ? `?afterId=${afterId}` : '';
  const res = await fetch(`${base}/realtime/stream${qs}`, {
    method: 'GET',
    headers: {
      Accept: 'text/event-stream',
      Authorization: `Bearer ${token}`,
    },
    signal: ac.signal,
  });
  assert.equal(res.status, 200, `SSE HTTP ${res.status}`);
  const reader = res.body.getReader();
  const decoder = new TextDecoder('utf8');
  let buffer = '';

  async function nextFrames(targetCount = 1, timeoutMs = 6000) {
    const frames = [];
    const deadline = Date.now() + timeoutMs;
    while (frames.length < targetCount && Date.now() < deadline) {
      const remaining = Math.max(50, deadline - Date.now());
      const chunkRes = await Promise.race([
        reader.read(),
        new Promise((_, rej) => setTimeout(() => rej(new Error('SSE read timeout')), remaining)),
      ]);
      if (chunkRes.done) break;
      buffer += decoder.decode(chunkRes.value, { stream: true });
      let idx;
      while ((idx = buffer.indexOf('\n\n')) >= 0) {
        const block = buffer.slice(0, idx);
        buffer = buffer.slice(idx + 2);
        let event = 'message';
        let id = null;
        let dataStr = '';
        for (const line of block.split(/\r?\n/)) {
          if (line.startsWith('event:')) event = line.slice(6).trim();
          else if (line.startsWith('id:')) id = line.slice(3).trim();
          else if (line.startsWith('data:')) dataStr += line.slice(5).trimStart();
        }
        if (event !== 'ping' && dataStr) {
          frames.push({ event, id: id ? Number(id) : null, data: JSON.parse(dataStr) });
        }
      }
    }
    return frames;
  }

  return {
    nextFrames,
    close: () => ac.abort(),
  };
}

let createdRuleIdsToRestore = null;
let alertRuleEditedId = null;

try {
  mockWebhook.listen(0, '127.0.0.1');
  await once(mockWebhook, 'listening');

  token = (await ok('/auth/login', { username: 'admin', password: 'admin123' })).tokenValue;
  const calendar = await ok('/system/calendar/trade-info');
  if (!calendar.tradingDay) {
    await ok('/system/calendar/update-day', { calDate: calendar.baseDate, isTrading: 1, remark: 'P1 test fixture' }, 'PUT');
  }

  // 1. SSE connect & get initial cursor
  const sse1 = await openSseReader();
  const initFrames = await sse1.nextFrames(1, 5000);
  assert.equal(initFrames[0]?.event, 'connected');
  const startCursor = Number(initFrames[0].data.cursorId);
  sse1.close();

  // 2. Risk rule versioning: publish strict cap, verify limit enforcement & immutable BLOCK evidence, then restore baseline
  const prevRule = await ok('/risk-control/rules/active');
  createdRuleIdsToRestore = prevRule;

  const strictRule = await ok('/risk-control/rules/create?publishImmediately=true', {
    ruleCode: 'GLOBAL_TRADE_RISK',
    ruleName: 'P1临时严控规则',
    singleOrderLimitFen: 500000,
    forbidCrossRisk: 1,
    defaultCoolingHours: 24,
    blacklistBlockMode: 'PURCHASE_ONLY',
    remark: `P1 test ${runId}`,
  });
  assert.equal(strictRule.status, 'ACTIVE');
  assert.equal(Number(strictRule.singleOrderLimitFen), 500000);

  const overCapRes = await rawFetch('/trade/order/create', {
    bizType: 0,
    customerId: 3,
    productId: 3,
    amount: 600000,
    clientReqId: `p1-cap-${runId}`,
  });
  assert.equal(overCapRes.json.code, 1005000023, `Expected global single limit block, got ${overCapRes.text}`);

  const blockEvPage = await ok('/risk-control/evidence/page?decision=BLOCK&customerId=3&pageNo=1&pageSize=10');
  assert.ok(blockEvPage.list.length >= 1, 'Expected persisted BLOCK evidence even after rolled-back order');
  const capEvCheck = await ok(`/risk-control/evidence/${blockEvPage.list[0].id}/verify`);
  assert.equal(capEvCheck.intact, true);

  // Restore permissive rule so normal orders proceed
  await ok('/risk-control/rules/create?publishImmediately=true', {
    ruleCode: 'GLOBAL_TRADE_RISK',
    ruleName: prevRule.ruleName || '全平台交易准入与适当性风控基线',
    singleOrderLimitFen: null,
    dailyCustLimitFen: null,
    defaultCoolingHours: 24,
    forbidCrossRisk: 0,
    blacklistBlockMode: 'PURCHASE_ONLY',
    remark: 'P1 restore baseline',
  });
  console.log('PASS operational risk rule versioning, global limit block & SHA-256 evidence');

  // 3. Configure signed alert webhook on RISK_BLACKLIST_HIT & test webhook + blacklist interception
  const rules = await ok('/alert/rules');
  const riskAlertRule = rules.find((r) => r.ruleCode === 'RISK_BLACKLIST_HIT');
  assert.ok(riskAlertRule, 'Expected RISK_BLACKLIST_HIT alert rule');
  alertRuleEditedId = riskAlertRule.id;
  await ok('/alert/rules', {
    id: riskAlertRule.id,
    webhookUrl: `http://127.0.0.1:${mockWebhook.address().port}/webhook`,
    cooldownMinutes: 1,
    enabled: 1,
  }, 'PUT');
  const whTest = await ok(`/alert/rules/${riskAlertRule.id}/test-webhook`, {});
  assert.equal(whTest.ok, true, `Webhook test failed: ${JSON.stringify(whTest)}`);
  assert.ok(receivedWebhooks.length >= 1, 'Expected signed alert webhook delivery');

  // Add customer 3 to blacklist -> attempt purchase -> assert blocked + evidence + alert -> release blacklist
  const bl = await ok('/risk-control/blacklist/add', {
    targetType: 'CUSTOMER_ID',
    targetValue: '3',
    targetName: 'P1 Blacklist Test Customer',
    riskLevel: 'CRITICAL',
    source: 'AML',
    reason: `P1 AML test ${runId}`,
  });
  const blOrderRes = await rawFetch('/trade/order/create', {
    bizType: 0,
    customerId: 3,
    productId: 3,
    amount: 100000,
    clientReqId: `p1-bl-${runId}`,
  });
  assert.equal(blOrderRes.json.code, 1005000022, `Expected blacklist hit 1005000022, got ${blOrderRes.text}`);

  await ok(`/risk-control/blacklist/${bl.id}/release`, { remark: 'P1 test verified and released' });
  const orderOk = await ok('/trade/order/create', {
    bizType: 0,
    customerId: 3,
    productId: 3,
    amount: 100000,
    clientReqId: `p1-ok-${runId}`,
  });
  assert.ok(orderOk.orderNo, 'Expected order created after blacklist release');
  const evAfter = JSON.parse(orderOk.riskEvidenceJson);
  assert.ok(evAfter.riskRuleVersionNo >= 2, 'riskEvidenceJson must record active rule version');
  assert.equal(evAfter.blacklistHit, false);
  console.log('PASS multi-dimension blacklist interception, release & signed alert webhook');

  // 4. Cursor replay & live SSE verification: pull missed events since startCursor & replay via SSE afterId
  const pulled = await ok(`/realtime/pull?afterId=${startCursor}&limit=50`);
  assert.ok(pulled.events.some((e) => e.bizNo === orderOk.orderNo && e.topic === 'TRADE'),
    'Cursor replay (/realtime/pull) must recover ORDER_CREATED event');
  assert.ok(pulled.events.some((e) => e.topic === 'RISK'),
    'Cursor replay must recover RISK events');

  const sseReplay = await openSseReader(startCursor);
  const replayedFrames = await sseReplay.nextFrames(3, 5000);
  sseReplay.close();
  assert.ok(replayedFrames.some((f) => f.event === 'TRADE' || f.event === 'RISK'),
    `Expected SSE reconnect replay frames since cursor ${startCursor}, got ${JSON.stringify(replayedFrames)}`);
  console.log('PASS SSE real-time push & disconnect cursor replay');

  // 5. Intraday Monitor + Alert Ack/Resolve lifecycle
  const scanRes = await ok('/monitor/scan', {});
  assert.ok(scanRes.scannedRules >= 5);
  const overview = await ok('/monitor/intraday');
  assert.ok(overview.summary && 'openAlertCount' in overview.summary);
  assert.ok(Array.isArray(overview.riskBlocksToday) && overview.riskBlocksToday.length >= 1);

  const unread = await ok('/alert/unread-count');
  assert.ok(Number(unread.openCount) >= 1, 'Expected >=1 open alert');
  const alertPage = await ok('/alert/page?status=OPEN&pageNo=1&pageSize=10');
  assert.ok(alertPage.list.length >= 1);
  const targetAlert = alertPage.list[0];
  const acked = await ok(`/alert/${targetAlert.id}/ack`, {});
  assert.equal(acked.status, 'ACKED');
  const resolved = await ok(`/alert/${targetAlert.id}/resolve`, { remark: 'P1 monitor test resolved' });
  assert.equal(resolved.status, 'RESOLVED');
  console.log('PASS intraday anomaly monitor, alert scan & ack/resolve lifecycle');

  // 6. Export Center + SHA-256 Audit History
  const expReconcile = await rawFetch(`/export/reconcile-statement?statementDate=${orderOk.applyDate}`);
  assert.equal(expReconcile.status, 200);
  assert.ok(expReconcile.headers.get('x-sam-export-no')?.startsWith('EX'));
  assert.equal(expReconcile.buf[0], 0xef);

  const expVoucher = await rawFetch(`/export/trade-voucher/${orderOk.id}`);
  assert.equal(expVoucher.status, 200);
  assert.ok(expVoucher.text.includes(orderOk.orderNo));

  const expOrders = await rawFetch(`/export/trade-orders?status=SUBMIT`);
  assert.equal(expOrders.status, 200);
  assert.ok(expOrders.text.includes(orderOk.orderNo));

  const expHoldings = await rawFetch(`/export/holding-statement`);
  assert.equal(expHoldings.status, 200);

  const expRisk = await rawFetch(`/export/risk-evidence?decision=BLOCK`);
  assert.equal(expRisk.status, 200);
  assert.ok(Number(expRisk.headers.get('x-sam-row-count')) >= 1);

  const history = await ok('/export/history?pageNo=1&pageSize=10');
  assert.ok(Number(history.total) >= 5, 'Expected >=5 export_record audit rows');
  console.log('PASS unified statement & voucher export center with SHA-256 audit log');
} finally {
  if (token && alertRuleEditedId) {
    await rawFetch('/alert/rules', { id: alertRuleEditedId, webhookUrl: '' }, 'PUT').catch(() => {});
  }
  mockWebhook.closeAllConnections();
  mockWebhook.close();
}
