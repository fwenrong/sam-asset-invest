// Run against a running SAM server with MySQL + Redis initialized and SAM_TA_SFTP_MODE=LOCAL_DIR.
import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';

const base = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';
const runId = randomUUID();
const stageDir = process.env.SAM_TA_SFTP_LOCAL_DIR || path.join(process.cwd(), 'target', 'ofd-stage');

let token;

async function api(urlPath, body, method = body === undefined ? 'GET' : 'POST') {
  const headers = token ? { Authorization: `Bearer ${token}` } : {};
  let payload;
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  const resp = await fetch(`${base}${urlPath}`, { method, headers, body: payload });
  const text = await resp.text();
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(`HTTP ${resp.status} non-JSON response on ${urlPath}: ${text.slice(0, 200)}`);
  }
}

async function ok(urlPath, body, method) {
  const json = await api(urlPath, body, method);
  assert.equal(json.code, 0, `${urlPath} failed: ${JSON.stringify(json)}`);
  return json.data;
}

function padRight(val, len) {
  const s = String(val ?? '');
  return s.length >= len ? s.slice(0, len) : s + ' '.repeat(len - s.length);
}

function padZero(val, len) {
  const s = String(val ?? '0');
  return s.length >= len ? s.slice(-len) : '0'.repeat(len - s.length) + s;
}

async function main() {
  const login = await ok('/auth/login', { username: 'admin', password: 'admin123' });
  token = login.tokenValue;

  const cal = await ok('/system/calendar/trade-info');
  const bizDate = cal.baseDate;
  const compact = bizDate.replaceAll('-', '');
  await ok('/system/calendar/update-day', { calDate: bizDate, isTrading: 1, remark: 'OFD test' }, 'PUT');

  // 1. Account OFD (A1 OPEN export -> FIXED_GBK, then A2 import -> OPENED + taAccountNo)
  const customerId = await ok('/customer/create', {
    name: `OFD测试机构_${runId.slice(0, 6)}`,
    type: 1,
    certType: 1,
    certNo: `91310000OFD${runId.replaceAll('-', '').slice(0, 8)}`,
    mobile: '13900139000',
    riskLevel: 'R4',
  });
  const custBefore = await ok(`/customer/detail?id=${customerId}`);
  assert.equal(custBefore.taAccountStatus, 'UNOPENED');

  const a1Export = await ok(`/ta/ofd/account/export?actionType=OPEN&bizDate=${bizDate}&format=FIXED_GBK`, {});
  assert.equal(a1Export.formatType, 'FIXED_GBK');
  assert.ok(a1Export.content.startsWith('OFDCFDAT\n20\n'));
  assert.ok(a1Export.content.includes(custBefore.customerNo));

  const custSent = await ok(`/customer/detail?id=${customerId}`);
  assert.equal(custSent.taAccountStatus, 'OPEN_SENT');

  const assignedTaNo = `98${compact.slice(2)}${String(customerId).padStart(4, '0')}`.slice(0, 12);
  const a2Line = padRight(`ACC${compact}${custBefore.customerNo}`, 24)
    + padRight(`TA${compact}0001`, 20)
    + '101'
    + padRight(custBefore.customerNo, 17)
    + padRight(assignedTaNo, 12)
    + '0000'
    + compact
    + padRight('OPENED OK', 60);
  const a2Content = [
    'OFDCFDAT', '20', 'CSDSC', 'SAM001', compact, '001', 'A2', '008',
    'AppSheetSerialNo', 'TASerialNo', 'BusinessCode', 'TransactionAccountID',
    'TAAccountID', 'ReturnCode', 'ConfirmDate', 'ErrorDetail',
    '00000001', a2Line, 'OFDCFEND', '',
  ].join('\n');

  const a2Import = await ok('/ta/ofd/account/import', {
    fileName: `OFD_CSDSC_SAM001_${compact}_A2.txt`,
    content: a2Content,
  });
  assert.equal(a2Import.formatType, 'FIXED_GBK');
  assert.equal(a2Import.successCount, 1);

  const custOpened = await ok(`/customer/detail?id=${customerId}`);
  assert.equal(custOpened.taAccountStatus, 'OPENED');
  assert.equal(custOpened.taAccountNo, assignedTaNo);
  console.log('PASS OFD A1/A2 fixed-width GBK account open & confirm round-trip');

  // 2. Param OFD 05 (NAV) & 06 (Dividend Param) FIXED_GBK import + export (isolated test products)
  const suffix4 = runId.replaceAll('-', '').replaceAll(/[a-f]/g, '9').slice(0, 4);
  const codeA = `97${suffix4}`;
  const codeB = `96${suffix4}`;
  const prodAId = await ok('/product/create', {
    productCode: codeA,
    name: `OFD测试净值产品_${suffix4}`,
    shortName: `OFD净值${suffix4}`,
    type: 2,
    riskLevel: 'R3',
    nav: 1.0,
    feePurchase: 0.015,
    feeRedeem: 0.005,
    feeManagement: 0.012,
    status: 0,
  });
  const prodBId = await ok('/product/create', {
    productCode: codeB,
    name: `OFD拉取净值产品_${suffix4}`,
    shortName: `OFD拉取${suffix4}`,
    type: 2,
    riskLevel: 'R3',
    nav: 1.0,
    feePurchase: 0.015,
    feeRedeem: 0.005,
    feeManagement: 0.012,
    status: 0,
  });
  assert.ok(prodAId && prodBId);

  const buildNav05 = (pCode) => {
    const line = padRight(pCode, 6)
      + padRight('TEST_FUND', 40)
      + padZero('13456', 8) // 1.3456
      + padZero('15456', 8) // 1.5456
      + padZero('0', 10)
      + padZero('0', 8)
      + compact
      + '0';
    return [
      'OFDCFDAT', '20', 'CSDSC', 'SAM001', compact, '001', '05', '008',
      'FundCode', 'FundName', 'NAV', 'AccumulativeNAV', 'Profit10k', 'Annualized7d', 'NavDate', 'FundStatus',
      '00000001', line, 'OFDCFEND', '',
    ].join('\n');
  };

  const nav05Content = buildNav05(codeA);
  const nav05Res = await ok('/ta/ofd/nav/import', {
    fileName: `OFD_CSDSC_SAM001_${compact}_05.txt`,
    content: nav05Content,
  });
  assert.equal(nav05Res.formatType, 'FIXED_GBK');
  assert.equal(nav05Res.successCount, 1);
  const nav05Export = await ok(`/ta/ofd/nav/export?navDate=${bizDate}&format=FIXED_GBK`, {});
  assert.ok(nav05Export.content.includes(codeA));

  const planNo = `FH${compact}${runId.slice(0, 5).toUpperCase()}`;
  const div06Line = padRight(planNo, 24)
    + padRight(codeA, 6)
    + compact
    + compact
    + compact
    + padZero('1250', 10) // 0.1250 per unit
    + '0'
    + padRight('ANNOUNCED', 12);
  const div06Content = [
    'OFDCFDAT', '20', 'CSDSC', 'SAM001', compact, '001', '06', '008',
    'PlanNo', 'FundCode', 'RecordDate', 'ExDividendDate', 'DividendDate', 'DividendPerUnit', 'DefDividendMethod', 'PlanStatus',
    '00000001', div06Line, 'OFDCFEND', '',
  ].join('\n');
  const div06Res = await ok('/ta/ofd/dividend-param/import', {
    fileName: `OFD_CSDSC_SAM001_${compact}_06.txt`,
    content: div06Content,
  });
  assert.equal(div06Res.successCount, 1);
  const div06Export = await ok(`/ta/ofd/dividend-param/export?bizDate=${bizDate}&format=FIXED_GBK`, {});
  assert.ok(div06Export.content.includes(planNo));
  console.log('PASS OFD 05 (NAV) & 06 (Dividend Param) FIXED_GBK import/export');

  // 3. SFTP / LOCAL_DIR automatic push + OFDINDEX build + verified pull + tamper rejection
  const status = await ok('/ta/ofd/sftp/status');
  assert.equal(status.mode, 'LOCAL_DIR');
  const pushRes = await ok(`/ta/ofd/sftp/push?bizDate=${bizDate}&format=FIXED_GBK`, {});
  assert.ok(pushRes.indexFileName?.startsWith('OFDINDEX_'));
  const uploadDir = path.join(stageDir, 'upload');
  assert.ok(existsSync(path.join(uploadDir, pushRes.indexFileName)), 'OFDINDEX must be uploaded');

  // Stage a valid 05 + OFDINDEX bundle in download/ and pull
  const dlDir = path.join(stageDir, 'download');
  const archDir = path.join(stageDir, 'archive');
  mkdirSync(dlDir, { recursive: true });
  const pull05Name = `OFD_CSDSC_SAM001_${compact}_05_PULL.txt`;
  const pull05Content = buildNav05(codeB);
  const pull05Buf = Buffer.from(pull05Content, 'ascii');
  writeFileSync(path.join(dlDir, pull05Name), pull05Buf);
  const sum16 = createHash('sha256').update(pull05Buf).digest('hex').slice(0, 16);

  const builtIdx = await ok('/ta/ofd/index/build', {
    bizDate,
    format: 'FIXED_GBK',
    entries: [{ fileName: pull05Name, fileType: '05', recordCount: 1, fileSizeBytes: pull05Buf.length, checksum16: sum16 }],
  });
  writeFileSync(path.join(dlDir, `OFDINDEX_${compact}.txt`), Buffer.from(builtIdx.content, 'ascii'));

  const pullRes = await ok('/ta/ofd/sftp/pull', {});
  assert.equal(pullRes.indexVerified, true);
  assert.equal(pullRes.processedCount, 1);
  assert.equal(pullRes.failedCount, 0);
  assert.ok(existsSync(path.join(archDir, pull05Name)), 'Processed file must be archived');
  assert.equal(readdirSync(dlDir).length, 0, 'Download dir must be empty after archive');

  // Tamper test: mismatching checksum in OFDINDEX must fail pull cleanly
  writeFileSync(path.join(dlDir, pull05Name), Buffer.from(pull05Content + '\n', 'ascii'));
  writeFileSync(path.join(dlDir, `OFDINDEX_${compact}.txt`), Buffer.from(builtIdx.content, 'ascii'));
  const badPull = await api('/ta/ofd/sftp/pull', {});
  assert.notEqual(badPull.code, 0, 'Tampered OFDINDEX bundle must be rejected');
  rmSync(dlDir, { recursive: true, force: true });
  console.log('PASS SFTP/LOCAL_DIR push, OFDINDEX verification, auto-pull archive & tamper rejection');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
