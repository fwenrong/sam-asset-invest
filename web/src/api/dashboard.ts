import request from './request'

export interface DashboardSummary {
  /** 管理规模（分） */
  totalScale: string
  /** 今日申购金额（分） */
  todayPurchase: string
  /** 今日赎回金额（分） */
  todayRedeem: string
  todoPayBills: number
  todoRedeemBills: number
  todoShareConfirm: number
  todoRegister: number
  todoDividend: number
  todos: Array<{ title: string; desc: string; target: string }>
}

export function getSummary() {
  return request.get('/dashboard/summary') as Promise<DashboardSummary>
}

export interface NavTrendSeries {
  productId: string
  productCode: string
  productName: string
  productType?: number
  productTypeName?: string
  latestNav?: string
  latestNavDate?: string
  changePct?: string
  dates: string[]
  navs: Array<string | number | null>
}

export interface NavTrendResp {
  mode: 'top10' | 'all' | 'custom' | string
  startDate: string
  endDate: string
  dates: string[]
  totalProductCount: number
  displayedCount: number
  series: NavTrendSeries[]
}

export function getNavTrend(params?: {
  mode?: 'top10' | 'all' | 'custom'
  productIds?: string[]
  startDate?: string
  endDate?: string
  limit?: number
}) {
  const query: Record<string, string | number | undefined> = {
    mode: params?.mode,
    startDate: params?.startDate,
    endDate: params?.endDate,
    limit: params?.limit,
  }
  if (params?.productIds && params.productIds.length > 0) {
    query.productIds = params.productIds.join(',')
  }
  return request.get('/dashboard/nav-trend', { params: query }) as Promise<NavTrendResp>
}

export interface NavProductOption {
  id: string
  productCode: string
  productName: string
  type?: number
  typeName?: string
  nav?: string
  navDate?: string
  scale?: string
}

export function getNavProducts() {
  return request.get('/dashboard/nav-products') as Promise<NavProductOption[]>
}

export interface BarSeries {
  name: string
  dates: string[]
  /** 金额（分），图表展示前用 utils/money.ts fenToYuan 转元 */
  values: string[]
}

export function getPurchaseRedeem() {
  return request.get('/dashboard/purchase-redeem') as Promise<BarSeries[]>
}

export interface PieItem {
  type?: number
  name: string
  /** 产品规模（分） */
  value: string
  productCount?: number
  sharePct?: string
}

export function getProductDistribution() {
  return request.get('/dashboard/product-distribution') as Promise<PieItem[]>
}

export interface RecentEvent {
  time: string
  text: string
  type: 'purchase' | 'redeem' | 'settle'
}

export function getRecentEvents() {
  return request.get('/dashboard/recent-events') as Promise<RecentEvent[]>
}
