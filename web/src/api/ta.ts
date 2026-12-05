import request from './request'

export interface TaConfirm {
  id: string
  confirmNo: string
  orderId?: string
  orderNo?: string
  bizType: number // 0 申购确认 1 赎回确认 2 红利再投
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  confirmDate: string
  nav: string
  confirmShares: string
  /** 确认金额（分） */
  confirmAmount: string
  /** 费用（分） */
  fee?: string
  status: number
}

export interface LedgerEntry {
  id: string
  customerId: string
  productId: string
  productCode: string
  bizType: number // 0 申购 1 赎回 2 再投 3 初始
  confirmNo?: string
  bizDate: string
  changeShares: string
  nav?: string
  /** 发生金额（分） */
  amount?: string
  afterShares: string
}

export function batchConfirm() {
  return request.post('/ta/batch-confirm') as Promise<{
    confirmedPurchase: number
    confirmedRedeem: number
    confirmedSwitch?: number
    registeredRecovered?: number
    failed: number
  }>
}

export function confirmSwitch(switchId: string) {
  return request.post('/ta/switch/confirm', null, { params: { switchId } }) as Promise<TaConfirm>
}

export function establishIpo(productId: string, establishDate?: string) {
  return request.post('/ta/ipo/establish', null, { params: { productId, establishDate } }) as Promise<{
    productId: string
    establishDate: string
    newStatus: number
    convertedCount: number
    failedCount: number
    totalShares: string
  }>
}

export interface HugeRedeemCheckResp {
  productId: string
  tradeDate: string
  prevTotalShares: string
  redeemAppliedShares: string
  purchaseAppliedShares: string
  netRedeemShares: string
  ratio: string
  threshold: string
  policy: string
  quotaShares: string
  triggered: boolean
}

export interface HugeRedeemDecisionRow {
  id: string
  productId: string
  productCode: string
  productName: string
  tradeDate: string
  prevTotalShares: string
  redeemAppliedShares: string
  purchaseAppliedShares: string
  netRedeemShares: string
  ratio: string
  threshold: string
  policy: string
  quotaShares: string
  confirmRatio?: string
  confirmedShares?: string
  deferredShares?: string
  cancelledShares?: string
  status: string
  operator?: string
  remark?: string
}

export function checkHugeRedeem(productId: string, tradeDate?: string) {
  return request.get('/ta/huge-redeem/check', { params: { productId, tradeDate } }) as Promise<HugeRedeemCheckResp>
}

export function processHugeRedeem(productId: string, tradeDate?: string, policy?: string) {
  return request.post('/ta/huge-redeem/process', null, {
    params: { productId, tradeDate, policy },
  }) as Promise<HugeRedeemDecisionRow>
}

export function getHugeRedeemPage(params: { productId?: string; pageNo: number; pageSize: number }) {
  return request.get('/ta/huge-redeem/page', { params }) as Promise<{ total: number; list: HugeRedeemDecisionRow[] }>
}

export interface MoneyFundAccrualRow {
  id: string
  productId: string
  customerId: string
  accrualDate: string
  holdingShares: string
  profit10k: string
  sharesGain: string
  ledgerNo?: string
}

export function settleMoneyFundYield(productId: string, profit10k: number, yieldDate?: string, annualized7d?: number) {
  return request.post('/ta/money-fund/settle-yield', null, {
    params: { productId, profit10k, yieldDate, annualized7d },
  }) as Promise<{
    productId: string
    yieldDate: string
    profit10k: string
    annualized7d: string
    settledCount: number
    skippedCount: number
    totalGainShares: string
  }>
}

export function getMoneyFundAccruals(params: {
  productId?: string
  customerId?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/ta/money-fund/accruals', { params }) as Promise<{
    total: number
    list: MoneyFundAccrualRow[]
  }>
}

export function getConfirmPage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  productId?: string
}) {
  return request.get('/ta/confirm/page', { params }) as Promise<{ total: number; list: TaConfirm[] }>
}

export function getLedgerPage(params: { pageNo: number; pageSize: number; bizType?: number }) {
  return request.get('/ta/ledger/page', { params }) as Promise<{ total: number; list: LedgerEntry[] }>
}

export function getTodaySummary() {
  return request.get('/ta/today-summary') as Promise<{
    count: number
    shares: string
    /** 确认金额（分） */
    amount: string
    /** 费用（分） */
    fee: string
  }>
}

export function dailyCheck() {
  return request.post('/ta/daily-check') as Promise<
    Array<{ customerId: string; productId: string; ledgerShares: string; holdingShares: string }>
  >
}
