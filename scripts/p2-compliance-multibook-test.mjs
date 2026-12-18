// End-to-end verification for P2-3:
// 1. Multi-legal-entity financial book isolation (BOOK-SH vs BOOK-HQ), role scope_book_codes enforcement,
//    balanced double-entry vouchers & per-book Trial Balance.
// 2. Granular Fund Account Anomaly monitoring (FAST_IN_OUT, STRUCTURED_SPLIT) + Alert triggering + Escalation to STR.
// 3. AML LVTR (0503/0502) & STR screening, PBOC-JR-0053 UTF-8 XML packet export with SHA-256 export_record audit & PBOC receipt submission.
import assert from 'node:assert/strict';
import { createHash, randomInt } from 'node:crypto';

const BASE = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';

async function rawFetch(path, { method, token, body } = {}) {
  const m = method || (body !== undefined ? 'POST' : 'GET');
  const res = await fetch(BASE + path, {
    method: m,
    signal: AbortSignal.timeout(15000),
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: body !== undefined ? (typeof body === 'string' ? body : JSON.stringify(body)) : undefined,
  });
  const buf = Buffer.from(await res.arrayBuffer());
  const text = buf.toString('utf8');
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {}
  return { status: res.status, headers: res.headers, buf, text, json };
}

async function ok(path, opts) {
  const r = await rawFetch(path, opts);
  assert.ok(r.json, `${path}: expected JSON, got HTTP ${r.status}: ${r.text.slice(0, 200)}`);
  assert.equal(r.json.code, 0, `${path} failed: ${JSON.stringify(r.json)}`);
  return r.json.data;
}

async function login(username, password) {
  const d = await ok('/auth/login', { method: 'POST', body: { username, password } });
  return d.tokenValue;
}

function collectMenuIds(nodes, out = []) {
  for (const n of nodes || []) {
    if (n.id) out.push(Number(n.id));
    if (n.children && n.children.length) collectMenuIds(n.children, out);
  }
  return out;
}

const suffix = String(randomInt(10000, 99999));
const adminToken = await login('admin', 'admin123');
const now = new Date();
const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;

// Ensure today is open trading day
const cal = await ok('/system/calendar/trade-info', { token: adminToken });
if (!cal.tradingDay) {
  await ok('/system/calendar/update-day', {
    method: 'PUT',
    token: adminToken,
    body: { calDate: cal.baseDate, isTrading: 1, remark: 'P2-3 multibook fixture' },
  });
}

// 1. Create secondary independent legal entity book BOOK-SH (org SH_CORP)
const shBook = await ok('/system/books', {
  method: 'POST',
  token: adminToken,
  body: {
    bookCode: 'BOOK-SH',
    bookName: `汇盈通上海独立法人账套${suffix}`,
    orgCode: 'SH_CORP',
    legalEntityName: '汇盈通上海资管有限公司',
    unifiedCreditCode: '91310000MA1SH8888X',
    pbocOrgCode: 'F3100000000009',
    fiscalYear: 2026,
    accountingStandard: 'CAS_FUND',
    amlLargePersonFen: 2000000, // 20,000.00 元 (testable person LVTR threshold)
    amlLargeInstFen: 5000000,   // 50,000.00 元
    amlSplitWindowHours: 24,
    amlDormantDays: 90,
    status: 0,
  },
});
assert.equal(shBook.bookCode, 'BOOK-SH');
assert.equal(shBook.orgCode, 'SH_CORP');

// 2. Create scoped role (ORG + scopeBookCodes=BOOK-SH) and user sh_ops_<suffix>
const menuTree = await ok('/system/menu/tree', { token: adminToken });
const allMenuIds = collectMenuIds(menuTree);
const roleId = await ok('/system/role/create', {
  method: 'POST',
  token: adminToken,
  body: {
    name: `上海法人操作员${suffix}`,
    code: `sh_ops_${suffix}`,
    sort: 90,
    dataScope: 'ORG',
    scopeBookCodes: 'BOOK-SH',
    remark: '仅限 BOOK-SH 独立账套',
  },
});
await ok('/system/role/assign-menus', {
  method: 'PUT',
  token: adminToken,
  body: { roleId: Number(roleId), menuIds: allMenuIds },
});

const shUsername = `shops${suffix}`;
await ok('/system/user/create', {
  method: 'POST',
  token: adminToken,
  body: {
    username: shUsername,
    nickname: `上海操作员${suffix}`,
    orgCode: 'SH_CORP',
    roleIds: [Number(roleId)],
  },
});
const shToken = await login(shUsername, 'Sam@2026!');

// Verify book scoping isolation for sh_ops
const currentBook = await ok('/system/books/current', { token: shToken });
assert.equal(currentBook.bookCode, 'BOOK-SH');

const visibleBooks = await ok('/system/books', { token: shToken });
assert.ok(visibleBooks.some((b) => b.bookCode === 'BOOK-SH'), 'sh_ops must see BOOK-SH');
assert.ok(!visibleBooks.some((b) => b.bookCode === 'BOOK-HQ'), 'sh_ops must NOT see BOOK-HQ');

const hqDetailDenied = await rawFetch('/system/books/detail?bookCode=BOOK-HQ', { token: shToken });
assert.notEqual(hqDetailDenied.json?.code, 0, 'Cross-book BOOK-HQ detail must be blocked');

const hqTbDenied = await rawFetch('/settlement/ledger/trial-balance?bookCode=BOOK-HQ', { token: shToken });
assert.notEqual(hqTbDenied.json?.code, 0, 'Cross-book BOOK-HQ trial balance must be blocked');

const hqExportDenied = await rawFetch('/export/fin-vouchers?bookCode=BOOK-HQ', { token: shToken });
assert.notEqual(hqExportDenied.json?.code, 0, 'Cross-book BOOK-HQ voucher export must be blocked');

// 3. Create 2 customers under SH_CORP / BOOK-SH + 1 SH product + 1 settled purchase bill for balanced voucher verification
const custFastId = await ok('/customer/create', {
  method: 'POST',
  token: shToken,
  body: {
    name: `沪快进测试${suffix}`,
    type: 0,
    certType: 0,
    certNo: `3101011990010${suffix.slice(0, 5)}`,
    mobile: '13800001111',
    riskLevel: 'R5',
    bankAccount: { bankName: '招商银行上海分行', bankNo: '308290003773', bankAccountNo: `62258801${suffix}01` },
  },
});
const custSplitId = await ok('/customer/create', {
  method: 'POST',
  token: shToken,
  body: {
    name: `沪拆单测试${suffix}`,
    type: 0,
    certType: 0,
    certNo: `3101011992020${suffix.slice(0, 5)}`,
    mobile: '13800002222',
    riskLevel: 'R5',
    bankAccount: { bankName: '工商银行上海分行', bankNo: '102290000016', bankAccountNo: `62220210${suffix}02` },
  },
});

const custFast = await ok(`/customer/detail?id=${custFastId}`, { token: shToken });
const accFast = custFast.fundAccounts[0];
assert.equal(accFast.bookCode, 'BOOK-SH');

const custSplit = await ok(`/customer/detail?id=${custSplitId}`, { token: shToken });
const accSplit = custSplit.fundAccounts[0];
assert.equal(accSplit.bookCode, 'BOOK-SH');

// Trigger FAST_IN_OUT + person 0503 LVTR on custFast:
// Recharge 22,000 yuan (>= 20,000 threshold), then withdraw 20,000 yuan (90.9% >= 80%, 1,000 yuan invest = 4.5% < 15%)
await ok('/customer/fund-account/recharge', {
  method: 'POST',
  token: shToken,
  body: { accountId: Number(accFast.id), amount: 2200000, channelCode: 'mock', remark: '快进1' },
});
await ok('/customer/fund-account/withdraw', {
  method: 'POST',
  token: shToken,
  body: { accountId: Number(accFast.id), amount: 2000000, channelCode: 'mock', remark: '快出1' },
});

// Trigger STRUCTURED_SPLIT on custSplit:
// 3 split recharges of 7,000 yuan each (700,000 * 3 = 2,100,000 >= 80% of 2,000,000, each < 2,000,000)
for (let i = 1; i <= 3; i++) {
  await ok('/customer/fund-account/recharge', {
    method: 'POST',
    token: shToken,
    body: { accountId: Number(accSplit.id), amount: 700000, channelCode: 'mock', remark: `拆单${i}` },
  });
}

// Create a BOOK-SH product & settle a purchase to generate balanced PURCHASE_ARRIVAL vouchers in BOOK-SH
const prodCodeSh = `96${suffix.slice(0, 4)}`;
const shProdId = await ok('/product/create', {
  method: 'POST',
  token: shToken,
  body: {
    productCode: prodCodeSh,
    name: `沪账套测试基${suffix}`,
    shortName: `沪基${suffix.slice(0, 3)}`,
    type: 2,
    riskLevel: 'R2',
    status: 0,
    nav: '1.0000',
    feePurchase: '0.0000',
    feeRedeem: '0.0000',
    feeManagement: '0.0050',
    feeCustodian: '0.0010',
  },
});
const shProd = await ok(`/product/detail?id=${shProdId}`, { token: shToken });
assert.equal(shProd.bookCode, 'BOOK-SH');

const orderRes = await ok('/trade/order/create', {
  method: 'POST',
  token: shToken,
  body: {
    bizType: 0,
    customerId: Number(custFastId),
    productId: Number(shProdId),
    amount: 100000, // 1,000.00 yuan
    clientReqId: `sh-sub-${suffix}`,
  },
});
await ok('/settlement/ensure-bills', { method: 'POST', token: shToken });
const billPage = await ok(`/settlement/bill/page?billType=0&pageNo=1&pageSize=20`, { token: shToken });
const shBill = billPage.list.find((b) => b.orderNo === orderRes.orderNo);
assert.ok(shBill, 'BOOK-SH settlement bill should exist');
assert.equal(shBill.bookCode, 'BOOK-SH');

await ok(`/settlement/purchase/confirm-arrival?billId=${shBill.id}`, {
  method: 'POST',
  token: shToken,
});

// Check per-book Trial Balance on BOOK-SH (must balance!) & isolation from BOOK-HQ
const tbSh = await ok('/settlement/ledger/trial-balance?bookCode=BOOK-SH', { token: shToken });
assert.equal(tbSh.bookCode, 'BOOK-SH');
assert.equal(tbSh.balanced, true, 'BOOK-SH trial balance must satisfy SUM(D) == SUM(C)');
assert.ok(Number(tbSh.totalDebitFen) >= 100000, 'BOOK-SH must include purchase arrival voucher amount');
assert.equal(tbSh.totalDebitFen, tbSh.totalCreditFen);

// Export BOOK-SH vouchers CSV cleanly
const voucherCsv = await rawFetch('/export/fin-vouchers?bookCode=BOOK-SH', { token: shToken });
assert.equal(voucherCsv.status, 200);
assert.ok(voucherCsv.headers.get('x-sam-sha256'), 'Voucher export SHA-256 header required');
assert.ok(voucherCsv.text.includes('BOOK-SH'), 'Exported CSV must contain BOOK-SH entries');
assert.ok(!voucherCsv.text.includes('BOOK-HQ'), 'BOOK-SH voucher export must not leak BOOK-HQ rows');

// 4. Granular Fund Account Anomaly Scan + Alert + Escalate to AML STR
const anoScan = await ok(`/monitor/fund-anomalies/scan?bookCode=BOOK-SH&bizDate=${today}`, {
  method: 'POST',
  token: shToken,
});
assert.ok(anoScan.newAnomalies >= 2, `Expected >=2 anomalies in BOOK-SH, got ${JSON.stringify(anoScan)}`);

const anoPage = await ok('/monitor/fund-anomalies/page?bookCode=BOOK-SH&pageNo=1&pageSize=20', { token: shToken });
const fastAno = anoPage.list.find((a) => String(a.fundAccountId) === String(accFast.id) && a.anomalyType === 'FAST_IN_OUT');
const splitAno = anoPage.list.find((a) => String(a.fundAccountId) === String(accSplit.id) && a.anomalyType === 'STRUCTURED_SPLIT');
assert.ok(fastAno, 'FAST_IN_OUT anomaly must be detected for custFast');
assert.ok(splitAno, 'STRUCTURED_SPLIT anomaly must be detected for custSplit');
assert.ok(fastAno.relatedAlertNo, 'FAST_IN_OUT anomaly must trigger AlertRecord');

const hqAnoDenied = await rawFetch('/monitor/fund-anomalies/page?bookCode=BOOK-HQ', { token: shToken });
assert.notEqual(hqAnoDenied.json?.code, 0, 'sh_ops must not view BOOK-HQ anomalies');

// Handle & escalate FAST_IN_OUT manually to AML STR
const handledAno = await ok(`/monitor/fund-anomalies/${fastAno.id}/handle`, {
  method: 'POST',
  token: shToken,
  body: {
    targetStatus: 'CONFIRMED_SUSPICIOUS',
    handleRemark: '核实短时快进快出资金空转，升级上报可疑交易',
    escalateToAml: true,
  },
});
assert.equal(handledAno.status, 'CONFIRMED_SUSPICIOUS');
assert.ok(handledAno.relatedAmlReportNo, 'Handled anomaly must link relatedAmlReportNo');

// 5. Daily AML Screening + PBOC XML Export + Audit + Submission Receipt
const screenRes = await ok(`/aml/screen?reportDate=${today}&bookCode=BOOK-SH`, {
  method: 'POST',
  token: shToken,
});
assert.ok(screenRes.largeValueCreated >= 2, `Expected >=2 LVTR (0503) in BOOK-SH, got ${JSON.stringify(screenRes)}`);
assert.ok(screenRes.suspiciousCreated >= 1, `Expected >=1 STR in BOOK-SH, got ${JSON.stringify(screenRes)}`);

const amlPage = await ok('/aml/reports?bookCode=BOOK-SH&pageNo=1&pageSize=30', { token: shToken });
assert.ok(amlPage.list.some((r) => r.reportType === 'LARGE_VALUE' && r.featureCode === '0503'), '0503 LVTR must exist');
assert.ok(amlPage.list.some((r) => r.reportType === 'SUSPICIOUS'), 'STR report must exist');

// Consolidated PBOC XML export
const xmlRes = await rawFetch(`/export/aml-xml?bookCode=BOOK-SH&reportDate=${today}`, { token: shToken });
assert.equal(xmlRes.status, 200);
assert.ok(xmlRes.headers.get('content-type').includes('xml'), 'XML content-type required');
const xmlSha = xmlRes.headers.get('x-sam-sha256');
const expectedSha = createHash('sha256').update(xmlRes.buf).digest('hex');
assert.equal(xmlSha, expectedSha, 'PBOC XML export SHA-256 header must match payload digest');
assert.ok(xmlRes.text.includes('<AMLReport version="2.0" standard="PBOC-JR-0053"'), 'Standard PBOC header expected');
assert.ok(xmlRes.text.includes('<RICD>F3100000000009</RICD>'), 'PBOC reporting org code expected');
assert.ok(xmlRes.text.includes('<CRCD>0503</CRCD>'), 'CATI 0503 block expected');
assert.ok(xmlRes.text.includes('<STIF '), 'STIF block expected');

// Verify export_record captured XML audit row & submit PBOC receipt on one record
const expHist = await ok('/export/history?exportType=AML_PACKET_XML&pageNo=1&pageSize=10', { token: shToken });
assert.ok(expHist.list.some((e) => e.fileSha256 === xmlSha), 'export_record must audit AML XML SHA-256');

const targetAml = amlPage.list[0];
const submitted = await ok(`/aml/reports/${targetAml.id}/submit`, {
  method: 'POST',
  token: shToken,
  body: { receiptNo: `PBOC-SH-${suffix}` },
});
assert.equal(submitted.status, 'SUBMITTED');
assert.equal(submitted.pbocReceiptNo, `PBOC-SH-${suffix}`);

// Final admin check: verify Trial Balances across BOOK-HQ and BOOK-SH remain independently balanced
const tbHq = await ok('/settlement/ledger/trial-balance?bookCode=BOOK-HQ', { token: adminToken });
assert.equal(tbHq.balanced, true, 'BOOK-HQ trial balance must remain independently balanced');

console.log(`PASS p2-compliance-multibook-test (BOOK-SH isolation, anomalies=${anoScan.newAnomalies}, lvtr=${screenRes.largeValueCreated}, str=${screenRes.suspiciousCreated}, sha=${xmlSha.slice(0, 12)}...)`);
