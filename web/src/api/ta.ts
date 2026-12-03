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
