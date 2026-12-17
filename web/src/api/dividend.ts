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
  taxWithholdEnabled?: number
  personalTaxRate?: string
  institutionTaxRate?: string
  totalGrossAmount?: string
  totalTaxAmount?: string
  /** 分红总额（税后实发，分） */
  totalAmount?: string
  preExNav?: string
  exNav?: string
  xdCheckStatus?: string
  xdCheckRemark?: string
  method: number // 0 现金 1 再投 2 按客户偏好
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
  customerType?: number
  grossDividendAmount?: string
  taxRate?: string
  taxAmount?: string
  /** 分红金额（分） */
  dividendAmount: string
  method?: number
  reinvestShares?: string
  reinvestNav?: string
  status: string
}

export interface MethodChangeRow {
  id: string
  changeNo: string
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  fromMethod: number
  toMethod: number
  effectiveDate: string
  status: 'PENDING' | 'APPLIED' | 'CANCELLED'
  appliedTime?: string
  remark?: string
  createTime: string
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
  taxWithholdEnabled?: number
  personalTaxRate?: string
  institutionTaxRate?: string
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

export function verifyExDividendNav(planId: string, strict = false) {
  return request.post('/dividend/plan/xd-check', null, { params: { planId, strict } }) as Promise<Record<string, any>>
}

export function getMethodChangePage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  productId?: string
  status?: string
}) {
  return request.get('/dividend/method-change/page', { params }) as Promise<{
    total: number
    list: MethodChangeRow[]
  }>
}

export function submitMethodChange(data: {
  customerId: string
  productId: string
  toMethod: number
  remark?: string
  clientReqId?: string
}) {
  return request.post('/dividend/method-change/create', data) as Promise<MethodChangeRow>
}

export function applyMethodChange(id: string) {
  return request.post('/dividend/method-change/apply', null, { params: { id } })
}

export function cancelMethodChange(id: string) {
  return request.put('/dividend/method-change/cancel', null, { params: { id } })
}
