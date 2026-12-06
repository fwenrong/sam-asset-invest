import request from './request'

export interface SettlementBill {
  id: string
  billNo: string
  bizType: number // 0 缴款 1 返款
  sourceType: number // 0 交易订单 1 分红
  orderId?: string
  orderNo?: string
  customerId: string
  customerName: string
  /** 金额（分），展示用 utils/money.ts fenToYuan 转元 */
  amount: string
  bankName?: string
  bankAccountNo?: string
  /** 产品侧开户行（缴款=募集户；返款=产品专户） */
  channelBankName?: string
  /** 产品侧账户账号（流水匹配键） */
  channelAccountNo?: string
  /** 产品侧账户户名 */
  channelAccountName?: string
  status: string // PENDING/ARRIVED/TRANSFERRED/COMPLETED/CANCELLED
  channelName?: string
  channelTxnNo?: string
  confirmTime?: string
  remark?: string
  createTime: string
}

/* ---------- 银行流水 ---------- */

export interface FlowRow {
  id: string
  txnNo: string
  direction: number // 0 入金 1 出金
  /** 金额（分） */
  amount: string
  accountNo?: string
  counterAccountNo?: string
  counterAccountName?: string
  productId?: string
  summary?: string
  txnTime: string
  channel: string
  status: string // UNMATCHED / MATCHED
  billId?: string
  matchedTime?: string
  createTime: string
}

export function getFlowPage(params: {
  pageNo: number
  pageSize: number
  direction?: number
  status?: string
  keyword?: string
}) {
  return request.get('/settlement/flow/page', { params }) as Promise<{ total: number; list: FlowRow[] }>
}

export interface FlowCreate {
  txnNo: string
  direction: number
  /** 金额（分），页面输入元后经 yuanToFen 转换 */
  amount: number
  accountNo?: string
  counterAccountNo?: string
  counterAccountName?: string
  productId?: string
  summary?: string
}

export function createFlow(data: FlowCreate) {
  return request.post('/settlement/flow/create', data) as Promise<string>
}

export function matchFlow(txnId: string, billId: string) {
  return request.post('/settlement/flow/match', { txnId, billId })
}

export function getBillPage(params: {
  pageNo: number
  pageSize: number
  bizType?: number
  status?: string
  keyword?: string
}) {
  return request.get('/settlement/bill/page', { params }) as Promise<{ total: number; list: SettlementBill[] }>
}

export function getSummary() {
  return request.get('/settlement/summary') as Promise<Record<string, { count: number; /** 金额（分） */ amount: string }>>
}

export function ensureBills() {
  return request.post('/settlement/ensure-bills') as Promise<number>
}

export function confirmArrival(billId: string) {
  return request.post('/settlement/purchase/confirm-arrival', null, { params: { billId } })
}

export function executeTransfer(billId: string) {
  return request.post('/settlement/redeem/transfer', null, { params: { billId } })
}

export function confirmPayoutArrival(billId: string) {
  return request.post('/settlement/redeem/confirm-arrival', null, { params: { billId } })
}

/* ---------- 三方银行对账单导入与自动勾兑 ---------- */
export interface BankReconcileRow {
  id: string
  batchNo: string
  statementDate: string
  bankTxnNo?: string
  direction?: number
  bankAmount?: string
  ourAccountNo?: string
  counterAccountNo?: string
  counterAccountName?: string
  txnTime?: string
  summary?: string
  billId?: string
  billNo?: string
  billAmount?: string
  matchStatus: 'MATCHED' | 'AMOUNT_MISMATCH' | 'BANK_ONLY' | 'SYS_ONLY'
  resolved: number
  resolveRemark?: string
  resolveOperator?: string
  resolveTime?: string
}

export function importBankReconcile(data: {
  statementDate?: string
  csvContent?: string
}) {
  return request.post('/settlement/reconcile/import', data) as Promise<{
    batchNo: string
    statementDate: string
    importedCount: number
    matchedCount: number
    amountMismatchCount: number
    bankOnlyCount: number
    sysOnlyCount: number
    autoConfirmedCount: number
  }>
}

export function runBankReconcile(statementDate?: string) {
  return request.post('/settlement/reconcile/run', null, { params: { statementDate } }) as Promise<{
    statementDate: string
    newlyMatched: number
    autoConfirmed: number
    openDiscrepancies: number
  }>
}

export function getBankReconcilePage(params: {
  statementDate?: string
  matchStatus?: string
  resolved?: number
  pageNo: number
  pageSize: number
}) {
  return request.get('/settlement/reconcile/page', { params }) as Promise<{
    total: number
    list: BankReconcileRow[]
  }>
}

export function resolveBankReconcile(data: { id: string; billId?: string; remark?: string }) {
  return request.post('/settlement/reconcile/resolve', data) as Promise<BankReconcileRow>
}
