import request from './request'

export interface DashboardSummary {
  totalScale: string
  todayPurchase: string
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
  productCode: string
  productName: string
  dates: string[]
  navs: string[]
}

export function getNavTrend() {
  return request.get('/dashboard/nav-trend') as Promise<NavTrendSeries[]>
}

export interface BarSeries {
  name: string
  dates: string[]
  values: string[]
}

export function getPurchaseRedeem() {
  return request.get('/dashboard/purchase-redeem') as Promise<BarSeries[]>
}

export interface PieItem {
  name: string
  value: string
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
