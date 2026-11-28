import request from './request'

export interface DividendPlan {
  id: string
  planNo: string
  productId: string
  productCode: string
  productName: string
  recordDate: string
  exNavDate: string
  payDate: string
  dividendPerUnit: string
  /** 分红总额（分） */
  totalAmount?: string
  method: number // 0 现金 1 再投
  status: string // DRAFT/ANNOUNCED/GENERATED/PAID
  remark?: string
  createTime: string
}

export interface DividendDetail {
  id: string
  planId: string
  customerId: string
  customerName: string
  holdingShares: string
  /** 分红金额（分） */
  dividendAmount: string
  reinvestShares?: string
  reinvestNav?: string
  status: string
}

export function getPlanPage(params: {
  pageNo: number
  pageSize: number
  status?: string
  keyword?: string
  productId?: string
}) {
  return request.get('/dividend/plan/page', { params }) as Promise<{ total: number; list: DividendPlan[] }>
}

export function getDetails(planId: string) {
  return request.get('/dividend/detail/list', { params: { planId } }) as Promise<DividendDetail[]>
}

export function createPlan(data: {
  productId: string
  recordDate: string
  exNavDate: string
  payDate: string
  dividendPerUnit: string
  method: number
  remark?: string
}) {
  return request.post('/dividend/plan/create', data) as Promise<DividendPlan>
}

export function announcePlan(planId: string) {
  return request.post('/dividend/plan/announce', null, { params: { planId } })
}

export function generateDetails(planId: string) {
  return request.post('/dividend/plan/generate', null, { params: { planId } })
}

export function payPlan(planId: string) {
  return request.post('/dividend/plan/pay', null, { params: { planId } })
}
