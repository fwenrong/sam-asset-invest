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
  /** 默认分红方式：0-现金分红 1-红利再投 */
  dividendMethod?: number
  nav?: string
  /** 市值（分） */
  marketValue?: string
  /** 浮动盈亏（分） */
  profit?: string
  profitRate?: string
}

export interface HoldingPageQuery {
  pageNo: number
  pageSize: number
  customerId?: string
  productId?: string
  customerKeyword?: string
  productCode?: string
  productName?: string
  minShares?: number
  maxShares?: number
  /** 浮动盈亏下限（分） */
  minProfit?: number
  /** 浮动盈亏上限（分） */
  maxProfit?: number
  /** 浮动盈亏比例下限（%） */
  minProfitRate?: number
  /** 浮动盈亏比例上限（%） */
  maxProfitRate?: number
}

export function getHoldingPage(params: HoldingPageQuery) {
  return request.get('/holding/page', { params }) as Promise<{ total: number; list: HoldingRow[] }>
}

export function getHoldingsByCustomer(customerId: string) {
  return request.get('/holding/list-by-customer', { params: { customerId } }) as Promise<HoldingRow[]>
}

export interface HoldingSnapshotRow {
  id: string
  snapshotDate: string
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  orgCode: string
  shares: string
  frozenShares: string
  availableShares: string
  costAmount: string
  nav: string
  marketValue: string
  unrealizedProfit: string
  profitRate: string
  dividendMethod: number
}

export function generateHoldingSnapshots(snapshotDate?: string) {
  return request.post('/holding/snapshot/generate', null, { params: { snapshotDate } }) as Promise<{
    snapshotDate: string
    rowCount: number
    totalMarketValueFen: number
    totalCostAmountFen: number
    totalUnrealizedProfitFen: number
  }>
}

export function getHoldingSnapshotPage(params: {
  snapshotDate?: string
  customerId?: string
  productId?: string
  keyword?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/holding/snapshot/page', { params }) as Promise<{ total: number; list: HoldingSnapshotRow[] }>
}

export function getHoldingSnapshotSummary(snapshotDate?: string) {
  return request.get('/holding/snapshot/summary', { params: { snapshotDate } }) as Promise<Record<string, any>>
}
