import assert from 'node:assert/strict';
import { randomInt } from 'node:crypto';

const BASE = process.env.SAM_BASE_URL || 'http://127.0.0.1:48080';

async function api(path, { method = 'GET', token, body } = {}) {
  const res = await fetch(BASE + path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: 'Bearer ' + token } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  return res.json();
}

async function ok(path, { method = 'GET', token, body } = {}) {
  const j = await api(path, { method, token, body });
  assert.equal(j.code, 0, `${path} failed: ${JSON.stringify(j)}`);
  return j.data;
}

async function login(username, password) {
  const data = await ok('/auth/login', { method: 'POST', body: { username, password } });
  return data.tokenValue;
}

function fmtDateOffset(daysOffset) {
  const d = new Date(Date.now() + daysOffset * 86400_000);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

const suffix = String(randomInt(1000, 9999));

const adminToken = await login('admin', 'admin123');
const taToken = await login('ta01', 'sam@2026');

// Ensure today is open trading day
const cal = await ok('/system/calendar/trade-info', { token: adminToken });
if (!cal.tradingDay) {
  await ok('/system/calendar/update-day', {
    method: 'PUT',
    token: adminToken,
    body: { calDate: cal.baseDate, isTrading: 1, remark: 'P2 lifecycle test fixture' },
  });
}
const today = cal.baseDate || fmtDateOffset(0);
const tomorrow = fmtDateOffset(1);
const fiveDaysAgo = fmtDateOffset(-5);

// ---------- Scenario 1: 产品募集门槛校验 + 到期募集失败自动退款（含未缴款解冻 & 已缴款含息退回） ----------
const custBefore1 = await ok('/customer/detail?id=3', { token: adminToken });
const custAccBefore1 = custBefore1.fundAccounts[0];
assert.ok(custAccBefore1, 'Customer 3 fund account required');

const raiseProdId = await ok('/product/create', {
  method: 'POST',
  token: adminToken,
  body: {
    productCode: `98${suffix}`,
    name: `募集失败退款测试基金${suffix}`,
    shortName: `募败测${suffix}`,
    type: 2,
    riskLevel: 'R1',
    status: 3,
    raiseStartDate: fiveDaysAgo,
    raiseEndDate: today,
    raiseInterestRate: '0.0365',
    minEstablishAmount: 1000000, // 10,000.00 元门槛
    minEstablishHolders: 2,      // 至少 2 户门槛
    feePurchase: '0',
    feeRedeem: '0',
    feeManagement: '0',
    feeCustodian: '0',
  },
});

// Paid subscription 2,000.00 + Unpaid submit 1,000.00 (below 10,000 & 2-holder threshold)
const subPaid = await ok('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 0,
    customerId: 3,
    productId: Number(raiseProdId),
    amount: 200000,
    orderKind: 1,
    clientReqId: `raise-paid-${suffix}`,
  },
});
const subUnpaid = await ok('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 0,
    customerId: 3,
    productId: Number(raiseProdId),
    amount: 100000,
    orderKind: 1,
    clientReqId: `raise-unpaid-${suffix}`,
  },
});
assert.equal(subPaid.orderKind, 1);

await ok('/settlement/ensure-bills', { method: 'POST', token: adminToken });
const raiseBills = await ok(`/settlement/bill/page?bizType=0&keyword=${subPaid.orderNo}`, { token: adminToken });
const paidBill = raiseBills.list.find((b) => String(b.orderId) === String(subPaid.id));
assert.ok(paidBill, 'Expected purchase bill for paid subscription');
await ok(`/settlement/purchase/confirm-arrival?billId=${paidBill.id}`, { method: 'POST', token: adminToken });

const raiseSum = await ok(`/ta/ipo/raise-summary?productId=${raiseProdId}`, { token: adminToken });
assert.equal(raiseSum.eligible, false, 'Raise summary must show below minimum establish threshold');
assert.equal(Number(raiseSum.paidAmountFen), 200000);
assert.equal(Number(raiseSum.paidHolderCount), 1);

// Direct establishIpo must be rejected due to min threshold
const blockedEstablish = await api(`/ta/ipo/establish?productId=${raiseProdId}&establishDate=${today}`, {
  method: 'POST',
  token: taToken,
});
assert.notEqual(blockedEstablish.code, 0, 'establishIpo must reject when below minEstablishAmount / minEstablishHolders');

// EOD RAISE_SETTLE on bizDate=tomorrow detects raiseEndDate (today) < tomorrow and triggers automatic refund with 1 day interest
const eodRaiseRes = await ok(`/ta/eod/run-step?stepCode=RAISE_SETTLE&bizDate=${tomorrow}`, {
  method: 'POST',
  token: adminToken,
});
assert.equal(eodRaiseRes.status, 'SUCCESS', `RAISE_SETTLE EOD failed: ${JSON.stringify(eodRaiseRes)}`);

const failedProd = await ok(`/product/detail?id=${raiseProdId}`, { token: adminToken });
assert.equal(failedProd.status, 5, 'Expired underfunded raising product must transition to status=5 (募集失败)');
assert.ok(failedProd.raiseFailReason, 'raiseFailReason must be recorded');

assert.equal((await ok(`/trade/order/detail?id=${subPaid.id}`, { token: adminToken })).status, 'CANCELLED');
assert.equal((await ok(`/trade/order/detail?id=${subUnpaid.id}`, { token: adminToken })).status, 'CANCELLED');

const custAccAfter1 = (await ok('/customer/detail?id=3', { token: adminToken })).fundAccounts[0];
assert.equal(Number(custAccAfter1.frozenBalance), Number(custAccBefore1.frozenBalance),
  'Frozen amount must return to original after unpaid subscription unfreeze');
assert.equal(Number(custAccAfter1.balance) - Number(custAccBefore1.balance), 20,
  `Paid subscription principal + 1d interest (20 fen) must be refunded to balance (${custAccAfter1.balance} vs ${custAccBefore1.balance})`);

// New trades against raise-failed product must be blocked
const tradeOnFailed = await api('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 0,
    customerId: 3,
    productId: Number(raiseProdId),
    amount: 50000,
    clientReqId: `raise-after-fail-${suffix}`,
  },
});
assert.notEqual(tradeOnFailed.code, 0, 'Trades on status=5 product must be blocked');
console.log('PASS raise threshold block, EOD RAISE_SETTLE auto-refund (paid + unpaid) & status=5 archive');

// ---------- Scenario 2: 二阶段产品清盘流程（冻结清理 -> 双人复核 -> 全额归零与清盘返款结算） ----------
const liqProdId = await ok('/product/create', {
  method: 'POST',
  token: adminToken,
  body: {
    productCode: `97${suffix}`,
    name: `产品清盘流程测试基金${suffix}`,
    shortName: `清盘测${suffix}`,
    type: 1,
    riskLevel: 'R1',
    status: 0,
    feePurchase: '0',
    feeRedeem: '0',
    feeManagement: '0',
    feeCustodian: '0',
  },
});
await ok('/product/nav', {
  method: 'POST',
  token: adminToken,
  body: { productId: Number(liqProdId), navDate: today, nav: '1.5000' },
});

// Buy 1,500.00 -> PAID -> TA confirm & register => 1,000.00 shares
const liqBuy = await ok('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 0,
    customerId: 3,
    productId: Number(liqProdId),
    amount: 150000,
    clientReqId: `liq-buy-${suffix}`,
  },
});
await ok('/settlement/ensure-bills', { method: 'POST', token: adminToken });
const liqPayBills = await ok(`/settlement/bill/page?bizType=0&keyword=${liqBuy.orderNo}`, { token: adminToken });
const liqPayBill = liqPayBills.list.find((b) => String(b.orderId) === String(liqBuy.id));
await ok(`/settlement/purchase/confirm-arrival?billId=${liqPayBill.id}`, { method: 'POST', token: adminToken });
await ok(`/ta/confirm?orderId=${liqBuy.id}`, { method: 'POST', token: adminToken });
await ok(`/ta/register?orderId=${liqBuy.id}`, { method: 'POST', token: adminToken });

// Leave 1 unpaid purchase SUBMIT + 1 pending redeem SUBMIT to verify initiateLiquidation auto-cancels both cleanly
const submitBuy = await ok('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 0,
    customerId: 3,
    productId: Number(liqProdId),
    amount: 50000,
    clientReqId: `liq-sub-buy-${suffix}`,
  },
});
const submitRedeem = await ok('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 1,
    customerId: 3,
    productId: Number(liqProdId),
    redeemMode: 1,
    redeemShares: 100,
    clientReqId: `liq-sub-redeem-${suffix}`,
  },
});

const initRes = await ok(`/ta/liquidation/initiate?productId=${liqProdId}&liquidateDate=${today}&reason=${encodeURIComponent('持有人大会表决清盘')}`, {
  method: 'POST',
  token: adminToken,
});
assert.equal(initRes.newStatus, 2, 'Product must transition to status=2 (清算中)');
assert.equal(initRes.cancelledSubmitCount, 2, 'Both SUBMIT orders must be auto-cancelled & unfrozen');
assert.equal(initRes.blockingOrderCount, 0);
assert.equal((await ok(`/trade/order/detail?id=${submitBuy.id}`, { token: adminToken })).status, 'CANCELLED');
assert.equal((await ok(`/trade/order/detail?id=${submitRedeem.id}`, { token: adminToken })).status, 'CANCELLED');

// New trade must be blocked on status=2 product
const tradeWhileLiq = await api('/trade/order/create', {
  method: 'POST',
  token: adminToken,
  body: {
    bizType: 0,
    customerId: 3,
    productId: Number(liqProdId),
    amount: 30000,
    clientReqId: `liq-blocked-${suffix}`,
  },
});
assert.notEqual(tradeWhileLiq.code, 0, 'Trades on liquidating product must be rejected');

// Direct execution without Maker-Checker approval must be blocked
const directExec = await api(`/ta/liquidation/execute?productId=${liqProdId}&liquidateDate=${today}&liquidateNav=1.6000`, {
  method: 'POST',
  token: taToken,
});
assert.notEqual(directExec.code, 0, 'Direct liquidation execution must be blocked by strict PRODUCT_LIQUIDATE policy');

const liqPreview = await ok(`/ta/liquidation/preview?productId=${liqProdId}&liquidateNav=1.6000`, { token: adminToken });
assert.equal(liqPreview.holderCount, 1);
assert.equal(Number(liqPreview.totalShares), 1000);
assert.equal(Number(liqPreview.estimatedPayoutFen), 160000);
assert.equal(liqPreview.blockingOrderCount, 0);

// Submit Maker-Checker approval as admin, block self-approval, then approve as ta01
const liqApproval = await ok('/ta/liquidation/submit', {
  method: 'POST',
  token: adminToken,
  body: {
    productId: Number(liqProdId),
    liquidateDate: today,
    liquidateNav: '1.6000',
    reason: '合同终止执行清盘全额资产返还',
  },
});
const selfCheck = await api('/system/approval/approve', {
  method: 'POST',
  token: adminToken,
  body: { id: liqApproval.id, comment: 'self' },
});
assert.notEqual(selfCheck.code, 0, 'Maker must not self-approve PRODUCT_LIQUIDATE');

const checkedApproval = await ok('/system/approval/approve', {
  method: 'POST',
  token: taToken,
  body: { id: liqApproval.id, comment: '复核持仓及净值无误，同意清盘结算' },
});
assert.equal(checkedApproval.status, 'APPROVED');

const archivedProd = await ok(`/product/detail?id=${liqProdId}`, { token: adminToken });
assert.equal(archivedProd.status, 6, 'Product must reach terminal status=6 (已清盘)');
assert.equal(Number(archivedProd.scale), 0, 'Product scale must zero out after liquidation');

const custHoldingsAfterLiq = await ok(`/holding/page?customerId=3&productId=${liqProdId}&pageNo=1&pageSize=10`, { token: adminToken });
const hRow = custHoldingsAfterLiq.list.find((r) => String(r.productId) === String(liqProdId));
assert.ok(!hRow || Number(hRow.shares) === 0, 'Holder shares must be 0 after liquidation');

// Complete liquidation payout bill -> funds credited to customer 3 with LIQUIDATE_INFLOW
const custAccBeforePayout = (await ok('/customer/detail?id=3', { token: adminToken })).fundAccounts[0];
const liqPayoutBills = await ok(`/settlement/bill/page?bizType=1&status=PENDING&pageNo=1&pageSize=50`, { token: adminToken });
const liqOutBill = liqPayoutBills.list.find((b) => Number(b.sourceType) === 3 && Number(b.amount) === 160000 && String(b.remark || '').includes(`97${suffix}`));
assert.ok(liqOutBill, `Expected PENDING liquidation payout bill for 160000 fen, got ${JSON.stringify(liqPayoutBills.list)}`);

await ok(`/settlement/redeem/transfer?billId=${liqOutBill.id}&channelCode=mock`, { method: 'POST', token: adminToken });
await ok(`/settlement/redeem/confirm-arrival?billId=${liqOutBill.id}`, { method: 'POST', token: adminToken });

const custAccAfterPayout = (await ok('/customer/detail?id=3', { token: adminToken })).fundAccounts[0];
assert.equal(Number(custAccAfterPayout.balance) - Number(custAccBeforePayout.balance), 160000,
  'Liquidation payout must credit exact 160000 fen to customer fund account');

const ledgerDiffs = await ok('/ta/daily-check', { method: 'POST', token: adminToken });
assert.equal(ledgerDiffs.length, 0, `Expected 0 holding-ledger diffs after raise fail + liquidation, got ${JSON.stringify(ledgerDiffs)}`);

const fundRec = await ok(`/settlement/reconcile/run?statementDate=${today}`, { method: 'POST', token: adminToken });
assert.equal(Number(fundRec.fundLedgerDifferences), 0, `Expected 0 fundLedgerDifferences, got ${JSON.stringify(fundRec)}`);
console.log('PASS 2-stage product liquidation (freeze -> Maker-Checker -> shares zeroed -> payout settled -> 0 diffs)');
