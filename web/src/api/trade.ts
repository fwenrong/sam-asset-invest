import request from './request'

export interface OrderLog {
  id: string
  fromStatus?: string
  toStatus: string
  action: string
  operator: string
  remark?: string
  createTime: string
}

export interface OrderRow {
  id: string
  orderNo: string
  bizType: number // 0 申购/认购 1 赎回
  orderKind?: number // 0 普通申购 1 募集期认购
  redeemMode?: number // 0 按金额 1 按份额 2 全额清仓 3 T+0快速赎回
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  fundAccountId?: string
  applyDate: string
  confirmDate?: string
  /** 金额（分），展示用 utils/money.ts fenToYuan 转元 */
  amount: string
  shares?: string
  frozenShares?: string
  nav?: string
  /** 费用（分） */
  fee?: string
  appliedFeeRate?: string
  feeRemark?: string
  status: string
  statusLabel: string
  cancelReason?: string
  coolingUntil?: string
  callbackConfirmed?: number // 0 无须 1 待回访 2 已通过 -1 已拒绝
  callbackTime?: string
  callbackOperator?: string
  deferredDate?: string
  hugeFlag?: number
  largeRedeemAction?: number // 0 顺延下一交易日 1 取消未确认部分
  remark?: string
  createTime: string
  updateTime?: string
  logs?: OrderLog[]
}

export function getOrderPage(params: {
  pageNo: number
  pageSize: number
  bizType?: number
  status?: string
  customerId?: string
  keyword?: string
  beginDate?: string
  endDate?: string
}) {
  return request.get('/trade/order/page', { params }) as Promise<{ total: number; list: OrderRow[] }>
}

export function getOrderDetail(id: string) {
  return request.get('/trade/order/detail', { params: { id } }) as Promise<OrderRow>
}

export interface OrderPreviewResp {
  pass: boolean
  blockReason?: string
  riskCheckStatus: 'MATCH' | 'MISMATCH_CONFIRMABLE' | 'MISMATCH_BLOCKED' | 'EXPIRED'
  riskCheckMessage: string
  customerRiskLevel: string
  productRiskLevel: string
  isAdditionalPurchase: boolean
  fundAvailableBalance: string
  fundBalance: string
  totalShares: string
  frozenShares: string
  availableShares: string
  estimatedShares: string
  estimatedAmount?: string
  effectiveFeeRate: string
  estimatedFee: string
  estimatedNetOrPayout: string
  punitiveFeeTriggered: boolean
  feeRemark?: string
  applyDate?: string
  confirmDate?: string
  afterCutOff?: boolean
  cutOffNotice?: string
  orderKind?: number
  coolingPeriodHours?: number
  hugeRedeemWarning?: string
  quickRedeemAvailable?: boolean
  quickRedeemDailyRemaining?: string
}

export function previewOrder(data: {
  bizType: number
  redeemMode?: number
  customerId: string
  productId: string
  fundAccountId?: string
  amount?: number
  redeemShares?: number
  confirmRiskMismatch?: boolean
  orderKind?: number
  largeRedeemAction?: number
  orderTime?: string
}) {
  return request.post('/trade/order/preview', data) as Promise<OrderPreviewResp>
}

export function createOrder(data: {
  bizType: number
  redeemMode?: number
  customerId: string
  productId: string
  fundAccountId?: string
  /** 金额（分），页面输入元后经 yuanToFen 转换（按份额/全额清仓赎回可空） */
  amount?: number
  redeemShares?: number
  remark?: string
  clientReqId?: string
  confirmRiskMismatch?: boolean
  orderKind?: number
  largeRedeemAction?: number
  orderTime?: string
}) {
  return request.post('/trade/order/create', data) as Promise<OrderRow>
}

export function cancelOrder(id: string, reason?: string) {
  return request.put('/trade/order/cancel', { id, reason })
}

export function confirmOrderCallback(id: string, pass: boolean, remark?: string) {
  return request.put('/trade/order/callback-confirm', null, { params: { id, pass, remark } }) as Promise<OrderRow>
}

/* ==================== 基金转换 ==================== */
export interface SwitchOrderRow {
  id: string
  switchNo: string
  customerId: string
  customerName: string
  fromProductId: string
  fromProductCode: string
  fromProductName: string
  toProductId: string
  toProductCode: string
  toProductName: string
  switchMode: number
  switchShares: string
  frozenShares: string
  applyDate: string
  confirmDate?: string
  fromNav?: string
  toNav?: string
  outAmount?: string
  outFee?: string
  inFee?: string
  inNetAmount?: string
  inShares?: string
  feeRemark?: string
  status: string
  cancelReason?: string
  remark?: string
  createTime: string
}

export interface SwitchPreviewResp {
  pass: boolean
  blockReason?: string
  riskCheckStatus: 'MATCH' | 'MISMATCH_CONFIRMABLE' | 'MISMATCH_BLOCKED' | 'EXPIRED'
  riskCheckMessage: string
  fromTotalShares: string
  fromFrozenShares: string
  fromAvailableShares: string
  switchShares: string
  estimatedOutAmount: string
  estimatedOutFee: string
  estimatedInFee: string
  estimatedInNetAmount: string
  estimatedInShares: string
  punitiveFeeTriggered: boolean
  feeRemark?: string
  applyDate?: string
  confirmDate?: string
  afterCutOff?: boolean
  cutOffNotice?: string
}

export function getSwitchPage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  status?: string
  keyword?: string
}) {
  return request.get('/trade/switch/page', { params }) as Promise<{ total: number; list: SwitchOrderRow[] }>
}

export function previewSwitch(data: {
  customerId: string
  fromProductId: string
  toProductId: string
  switchMode: number
  switchShares?: number
  confirmRiskMismatch?: boolean
}) {
  return request.post('/trade/switch/preview', data) as Promise<SwitchPreviewResp>
}

export function createSwitch(data: {
  customerId: string
  fromProductId: string
  toProductId: string
  switchMode: number
  switchShares?: number
  confirmRiskMismatch?: boolean
  remark?: string
  clientReqId?: string
}) {
  return request.post('/trade/switch/create', data) as Promise<SwitchOrderRow>
}

export function cancelSwitch(id: string, reason?: string) {
  return request.put('/trade/switch/cancel', null, { params: { id, reason } }) as Promise<void>
}

/* ==================== 定投计划 ==================== */
export interface AipPlanRow {
  id: string
  planNo: string
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  fundAccountId?: string
  amount: string
  cycleType: 'DAILY' | 'WEEKLY' | 'MONTHLY'
  cycleValue: number
  nextExecDate: string
  lastExecDate?: string
  status: 'ACTIVE' | 'PAUSED' | 'TERMINATED'
  totalCount: number
  totalAmount: string
  failCount: number
  lastExecStatus?: string
  lastExecMsg?: string
  confirmRiskMismatch?: number
  remark?: string
  createTime: string
}

export interface AipExecLogRow {
  id: string
  planId: string
  planNo: string
  execDate: string
  status: 'SUCCESS' | 'FAILED'
  orderId?: string
  orderNo?: string
  amount: string
  message?: string
  createTime: string
}

export function getAipPage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  status?: string
  keyword?: string
}) {
  return request.get('/trade/aip/page', { params }) as Promise<{ total: number; list: AipPlanRow[] }>
}

export function createAipPlan(data: {
  customerId: string
  productId: string
  fundAccountId?: string
  amount: number
  cycleType: 'DAILY' | 'WEEKLY' | 'MONTHLY'
  cycleValue: number
  firstExecDate?: string
  confirmRiskMismatch?: boolean
  remark?: string
}) {
  return request.post('/trade/aip/create', data) as Promise<AipPlanRow>
}

export function pauseAipPlan(id: string) {
  return request.put('/trade/aip/pause', null, { params: { id } }) as Promise<void>
}

export function resumeAipPlan(id: string) {
  return request.put('/trade/aip/resume', null, { params: { id } }) as Promise<void>
}

export function terminateAipPlan(id: string) {
  return request.put('/trade/aip/terminate', null, { params: { id } }) as Promise<void>
}

export function executeAipOnce(id: string) {
  return request.post('/trade/aip/execute-once', null, { params: { id } }) as Promise<AipExecLogRow>
}

export function runDueAipPlans() {
  return request.post('/trade/aip/run-due') as Promise<{ success: number; failed: number; total: number }>
}

export function getAipLogs(params: { planId?: string; pageNo: number; pageSize: number }) {
  return request.get('/trade/aip/logs', { params }) as Promise<{ total: number; list: AipExecLogRow[] }>
}
