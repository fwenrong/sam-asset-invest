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
  status: string // PENDING/ARRIVED/TRANSFERRED/COMPLETED/CANCELLED
  channelName?: string
  channelTxnNo?: string
  confirmTime?: string
  remark?: string
  createTime: string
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
