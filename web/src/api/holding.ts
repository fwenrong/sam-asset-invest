import request from './request'

export interface HoldingRow {
  id: string
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  shares: string
  costAmount: string
  nav?: string
  marketValue?: string
  profit?: string
  profitRate?: string
}

export function getHoldingPage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  productId?: string
}) {
  return request.get('/holding/page', { params }) as Promise<{ total: number; list: HoldingRow[] }>
}

export function getHoldingsByCustomer(customerId: string) {
  return request.get('/holding/list-by-customer', { params: { customerId } }) as Promise<HoldingRow[]>
}
