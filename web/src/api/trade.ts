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
  bizType: number // 0 申购 1 赎回
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  applyDate: string
  confirmDate?: string
  /** 金额（分），展示用 utils/money.ts fenToYuan 转元 */
  amount: string
  shares?: string
  nav?: string
  /** 费用（分） */
  fee?: string
  status: string
  statusLabel: string
  cancelReason?: string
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

export function createOrder(data: {
  bizType: number
  customerId: string
  productId: string
  /** 金额（分），页面输入元后经 yuanToFen 转换 */
  amount: number
  remark?: string
  clientReqId?: string
}) {
  return request.post('/trade/order/create', data) as Promise<OrderRow>
}

export function cancelOrder(id: string, reason?: string) {
  return request.put('/trade/order/cancel', { id, reason })
}
