import request from './request'

export interface HoldingRow {
  id: string
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  shares: string
  frozenShares?: string
  availableShares?: string
  /** 持仓成本（分） */
  costAmount: string
  nav?: string
  /** 市值（分） */
  marketValue?: string
  /** 浮动盈亏（分） */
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
