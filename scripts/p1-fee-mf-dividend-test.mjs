// Run against a running SAM server with MySQL + Redis initialized.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';

const base = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';
const runId = randomUUID();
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
    throw new Error(`HTTP ${resp.status} non-JSON on ${urlPath}: ${text.slice(0, 200)}`);
  }
}

async function ok(urlPath, body, method) {
  const json = await api(urlPath, body, method);
  assert.equal(json.code, 0, `${urlPath} failed: ${JSON.stringify(json)}`);
  return json.data;
}

function isoOffset(baseDateStr, days) {
  const [y, m, d] = baseDateStr.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d + days));
  return dt.toISOString().slice(0, 10);
}

async function seedTradingDayAndNav(productId, dateStr, navVal) {
  await ok('/system/calendar/update-day', { calDate: dateStr, isTrading: 1, remark: 'P1-3 test' }, 'PUT');
  await ok('/product/nav', { productId, navDate: dateStr, nav: navVal });
}

async function buyAndRegister(customerId, productId, amountFen, suffix) {
  const order = await ok('/trade/order/create', {
    bizType: 0,
    customerId,
    productId,
    amount: amountFen,
    clientReqId: `p13-${runId}-${suffix}`,
  });
  await ok('/settlement/ensure-bills', {});
  const bills = await ok(`/settlement/bill/page?bizType=0&keyword=${order.orderNo}`);
  const bill = bills.list.find((b) => b.orderId === order.id);
  assert.ok(bill, 'Expected purchase bill');
  await ok(`/settlement/purchase/confirm-arrival?billId=${bill.id}`, {});
  await ok(`/ta/confirm?orderId=${order.id}`, {});
  await ok(`/ta/register?orderId=${order.id}`, {});
  return order;
}

async function main() {
  const login = await ok('/auth/login', { username: 'admin', password: 'admin123' });
  token = login.tokenValue;

  const cal = await ok('/system/calendar/trade-info');
  const today = cal.baseDate;
  const yesterday = isoOffset(today, -1);
  const twoDaysAgo = isoOffset(today, -2);
  await ok('/system/calendar/update-day', { calDate: today, isTrading: 1, remark: 'P1-3 today' }, 'PUT');
  await ok('/system/calendar/update-day', { calDate: yesterday, isTrading: 1, remark: 'P1-3 yesterday' }, 'PUT');
  await ok('/system/calendar/update-day', { calDate: twoDaysAgo, isTrading: 1, remark: 'P1-3 d-2' }, 'PUT');

  const suffix4 = runId.replaceAll('-', '').replaceAll(/[a-f]/g, '8').slice(0, 4);

  // 1. C-Class Sales Service Fee + Historical Snapshot Basis + Monthly Settlement + Bank Outflow Write-off
  const cProdId = await ok('/product/create', {
    productCode: `95${suffix4}`,
    name: `C类销售服务费测试_${suffix4}`,
    shortName: `C类${suffix4}`,
    type: 2,
    shareClass: 'C',
    riskLevel: 'R3',
    nav: 1.0,
    feePurchase: 0,
    feeRedeem: 0,
    feeManagement: 0.012,
    feeCustodian: 0.002,
    feeSalesService: 0.004,
    productBankName: '招商银行上海分行',
    productBankAccountNo: `62220095${suffix4}`,
    productBankAccountName: 'C类产品专户',
    status: 0,
  });
  await ok('/product/nav', { productId: cProdId, navDate: today, nav: 1.0 });
  await ok('/product/nav', { productId: cProdId, navDate: yesterday, nav: 1.0 });

  await buyAndRegister(1, cProdId, 1000000, 'c1'); // 10,000 yuan = 10,000 shares
  await ok(`/ta/eod/run-step?stepCode=HOLDING_SNAPSHOT&bizDate=${yesterday}`, {});

  // Redeem 4,000 shares today so current shares (6,000) differ from yesterday's snapshot (10,000)
  const partialRedeem = await ok('/trade/order/create', {
    bizType: 1, customerId: 1, productId: cProdId, redeemMode: 1, redeemShares: 4000,
    clientReqId: `p13-red-${runId}`,
  });
  await ok(`/ta/confirm?orderId=${partialRedeem.id}`, {});

  const histAccrual = await ok(`/ta/fee-accrual/run?accrualDate=${yesterday}&productId=${cProdId}`, {});
  assert.equal(histAccrual.accruedCount, 1);
  assert.equal(histAccrual.snapshotUsedCount, 1, 'Historical fee accrual must use holding_daily_snapshot');
  assert.ok(Number(histAccrual.totalSalesServiceFeeFen) > 0, 'C-class must accrue salesServiceFeeFen');

  const feePage = await ok(`/ta/fee-accrual/page?productId=${cProdId}&accrualDate=${yesterday}`);
  assert.equal(feePage.list.length, 1);
  assert.equal(Number(feePage.list[0].totalShares), 10000, 'Historical accrual must use snapshot 10000 shares, not current 6000');

  const settleRes = await ok(`/ta/fee-accrual/settle?productId=${cProdId}&startDate=${yesterday}&endDate=${today}`, {});
  assert.equal(settleRes.billCount, 1);
  const feeBillId = settleRes.bills[0].billId;
  const feeBillNo = settleRes.bills[0].billNo;

  const feePagePaying = await ok(`/ta/fee-accrual/page?productId=${cProdId}&accrualDate=${yesterday}`);
  assert.equal(feePagePaying.list[0].status, 'PAYING');
  assert.equal(feePagePaying.list[0].settlementBillNo, feeBillNo);

  await ok(`/settlement/redeem/transfer?billId=${feeBillId}`, {});
  const afterTransfer = await ok(`/settlement/bill/page?bizType=1&keyword=${feeBillNo}`);
  const feeBill = afterTransfer.list.find((b) => Number(b.id) === Number(feeBillId));
  if (feeBill && feeBill.status !== 'COMPLETED') {
    await ok(`/settlement/redeem/confirm-arrival?billId=${feeBillId}`, {});
  }

  const feePageSettled = await ok(`/ta/fee-accrual/page?productId=${cProdId}&accrualDate=${yesterday}`);
  assert.equal(feePageSettled.list[0].status, 'SETTLED');
  assert.ok(feePageSettled.list[0].settledTime);
  console.log('PASS C-class sales service fee, snapshot historical accrual & fee settlement lifecycle');

  // 2. Money Fund Unpaid Yield Accrual + Monthly Carry + Full Redeem Auto-Carry + EOD Step
  const mfId = await ok('/product/create', {
    productCode: `94${suffix4}`,
    name: `货基未付结转测试_${suffix4}`,
    shortName: `货基${suffix4}`,
    type: 3,
    shareClass: 'A',
    riskLevel: 'R1',
    nav: 1.0,
    feePurchase: 0,
    feeRedeem: 0,
    feeManagement: 0.003,
    feeCustodian: 0.0005,
    status: 0,
  });
  await ok('/product/nav', { productId: mfId, navDate: today, nav: 1.0 });
  await buyAndRegister(1, mfId, 1000000, 'mf1'); // 10,000 shares
  await buyAndRegister(2, mfId, 1000000, 'mf2'); // 10,000 shares

  const unpaid1 = await ok(`/ta/money-fund/accrue-unpaid?productId=${mfId}&yieldDate=${yesterday}&profit10k=1.5000`, {});
  assert.equal(unpaid1.accruedCount, 2);
  assert.equal(Number(unpaid1.totalUnpaidGainShares), 3.0);

  const carry1 = await ok(`/ta/money-fund/carry-monthly?productId=${mfId}&carryDate=${today}`, {});
  assert.equal(carry1.carriedCount, 2);
  assert.equal(Number(carry1.totalCarriedShares), 3.0);

  // Accrue again for today, then Customer 1 does a FULL redeem -> unpaid yield auto-carried into redeem payout
  await ok(`/ta/money-fund/accrue-unpaid?productId=${mfId}&yieldDate=${today}&profit10k=2.0000`, {});
  const h1MfBefore = (await ok('/holding/list-by-customer?customerId=1')).find((h) => Number(h.productId) === Number(mfId));
  const fullRedeem = await ok('/trade/order/create', {
    bizType: 1, customerId: 1, productId: mfId, redeemMode: 1, redeemShares: Number(h1MfBefore.shares),
    clientReqId: `p13-mf-full-${runId}`,
  });
  const mfConfirm = await ok(`/ta/confirm?orderId=${fullRedeem.id}`, {});
  assert.ok(Number(mfConfirm.confirmShares) > Number(h1MfBefore.shares), 'Full redeem must include auto-carried unpaid yield');

  const h1MfAfter = (await ok('/holding/list-by-customer?customerId=1')).find((h) => Number(h.productId) === Number(mfId));
  assert.equal(Number(h1MfAfter.shares), 0);
  const eodMf = await ok(`/ta/eod/run-step?stepCode=MONEY_FUND_YIELD&bizDate=${today}`, {});
  assert.equal(eodMf.status, 'SUCCESS');
  console.log('PASS money fund unpaid yield, monthly carry, full-redeem auto-carry & EOD step');

  // 3. Dividend Personal/Institutional Tax Withholding + Ex-Dividend (XD) NAV Check
  const divProdId = await ok('/product/create', {
    productCode: `93${suffix4}`,
    name: `分红除息计税测试_${suffix4}`,
    shortName: `分红${suffix4}`,
    type: 0,
    shareClass: 'A',
    riskLevel: 'R4',
    nav: 1.8,
    feePurchase: 0,
    feeRedeem: 0,
    feeManagement: 0.015,
    feeCustodian: 0.002,
    status: 0,
  });
  // twoDaysAgo=2.0 -> yesterday=1.8 (XD drop 0.20) -> today=1.8
  await seedTradingDayAndNav(divProdId, twoDaysAgo, 2.0);
  await seedTradingDayAndNav(divProdId, yesterday, 1.8);
  await seedTradingDayAndNav(divProdId, today, 1.8);

  const instCust2Id = await ok('/customer/create', {
    name: `测试机构分红户_${suffix4}`,
    type: 1,
    certType: 1,
    certNo: `91310000DIV${suffix4}02`,
    mobile: '13911113333',
    riskLevel: 'R5',
    bankAccount: {
      bankName: '工商银行北京分行',
      bankAccountNo: `62220293${suffix4}`,
      bankAccountName: `测试机构分红户_${suffix4}`,
    },
  });
  const instDetail = await ok(`/customer/detail?id=${instCust2Id}`);
  await ok('/customer/fund-account/recharge', {
    accountId: instDetail.fundAccounts[0].id,
    amount: 5000000,
    remark: 'P1-3 分红测试充值',
  });

  await buyAndRegister(1, divProdId, 900000, 'div-p');           // 个人: 9,000 yuan @ 1.8 = 5,000 shares
  await buyAndRegister(instCust2Id, divProdId, 900000, 'div-i'); // 机构: 9,000 yuan @ 1.8 = 5,000 shares

  const plan = await ok('/dividend/plan/create', {
    productId: divProdId,
    recordDate: twoDaysAgo,
    exNavDate: yesterday,
    payDate: today,
    dividendPerUnit: 0.2,
    method: 0,
    taxWithholdEnabled: 1,
    personalTaxRate: 0.2,
    institutionTaxRate: 0.0,
    remark: 'P1-3 税务与除息校核',
  });
  await ok(`/dividend/plan/announce?planId=${plan.id}`, {});
  await ok(`/dividend/plan/generate?planId=${plan.id}`, {});

  const xdPass = await ok(`/dividend/plan/xd-check?planId=${plan.id}&strict=true`, {});
  assert.equal(xdPass.xdCheckStatus, 'PASSED');

  const divDetails = await ok(`/dividend/detail/list?planId=${plan.id}`);
  const pDetail = divDetails.find((d) => Number(d.customerId) === 1);
  const iDetail = divDetails.find((d) => Number(d.customerId) === Number(instCust2Id));
  assert.ok(pDetail && iDetail);
  assert.equal(Number(pDetail.grossDividendAmount), 100000); // 5000 * 0.2 = 1000 yuan = 100000 fen
  assert.equal(Number(pDetail.taxAmount), 20000);            // 20% personal tax = 20000 fen
  assert.equal(Number(pDetail.dividendAmount), 80000);       // net = 80000 fen
  assert.equal(Number(iDetail.grossDividendAmount), 100000);
  assert.equal(Number(iDetail.taxAmount), 0);                // 0% institutional tax
  assert.equal(Number(iDetail.dividendAmount), 100000);

  await ok(`/dividend/plan/pay?planId=${plan.id}`, {});

  // Verify strict XD check rejects a plan whose exNav did NOT drop (today=1.8 vs yesterday=1.8)
  const badPlan = await ok('/dividend/plan/create', {
    productId: divProdId,
    recordDate: yesterday,
    exNavDate: today,
    payDate: today,
    dividendPerUnit: 0.2,
    method: 0,
  });
  const badXd = await api(`/dividend/plan/xd-check?planId=${badPlan.id}&strict=true`, {});
  assert.notEqual(badXd.code, 0, 'Strict XD check must reject un-deducted exNav');

  // Final daily check across entire system must remain 0 discrepancies
  const dc = await ok('/ta/daily-check', {});
  assert.equal(dc.length, 0, `Expected 0 dailyCheck diffs, got: ${JSON.stringify(dc)}`);
  console.log('PASS dividend personal/institutional tax withholding, XD NAV check & dailyCheck zero-diff');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
