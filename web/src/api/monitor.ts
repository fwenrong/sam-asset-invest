import request from './request'

export interface AlertRuleRow {
  id: string
  ruleCode: string
  ruleName: string
  category: string
  severity: 'WARN' | 'CRITICAL' | string
  thresholdVal: number
  cooldownMinutes: number
  webhookUrl?: string
  notifyStation: number
  enabled: number
  remark?: string
}

export interface AlertRecordRow {
  id: string
  alertNo: string
  ruleCode: string
  category: string
  severity: 'WARN' | 'CRITICAL' | string
  bizKey: string
  orgCode: string
  title: string
  content: string
  status: 'OPEN' | 'ACKED' | 'RESOLVED' | string
  ackBy?: string
  ackTime?: string
  resolveBy?: string
  resolveTime?: string
  resolveRemark?: string
  notifyStatus: string
  notifyError?: string
  createTime: string
}

export function getIntradayOverview() {
  return request.get('/monitor/intraday') as Promise<{
    summary: Record<string, any>
    stuckGatewayTxns: any[]
    failedGatewayTxns: any[]
    openReconcileDiffs: any[]
    unpaidOrderWarns: any[]
    coolingOrders: any[]
    missingNavProducts: any[]
    riskBlocksToday: any[]
    pendingApprovals: any[]
  }>
}

export function triggerMonitorScan() {
  return request.post('/monitor/scan') as Promise<Record<string, any>>
}

export function getAlertRules() {
  return request.get('/alert/rules') as Promise<AlertRuleRow[]>
}

export function saveAlertRule(data: Partial<AlertRuleRow>) {
  return request.put('/alert/rules', data) as Promise<AlertRuleRow>
}

export function testAlertWebhook(ruleId: string) {
  return request.post(`/alert/rules/${ruleId}/test-webhook`) as Promise<{
    ok: boolean
    message: string
    webhookUrl: string
  }>
}

export function getAlertPage(params: {
  status?: string
  severity?: string
  category?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/alert/page', { params }) as Promise<{ total: number; list: AlertRecordRow[] }>
}

export function getUnreadAlertCount() {
  return request.get('/alert/unread-count') as Promise<{
    openCount: number
    criticalCount: number
    ackedCount: number
  }>
}

export interface FundAnomalyRow {
  id: string
  anomalyNo: string
  bookCode: string
  orgCode: string
  customerId: string
  customerName: string
  fundAccountId: string
  accountNo: string
  anomalyType: string
  severity: string
  triggerAmountFen: string
  txnCount: number
  windowHours: number
  summary: string
  status: string
  relatedAlertNo?: string
  relatedAmlReportNo?: string
  handledBy?: string
  handledTime?: string
  handleRemark?: string
  createTime: string
}

export function getFundAnomaliesPage(params: {
  bookCode?: string
  anomalyType?: string
  status?: string
  severity?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/monitor/fund-anomalies/page', { params }) as Promise<{
    total: number
    list: FundAnomalyRow[]
  }>
}

export function scanFundAnomalies(params?: { bookCode?: string; bizDate?: string }) {
  return request.post('/monitor/fund-anomalies/scan', null, { params }) as Promise<Record<string, any>>
}

export function handleFundAnomaly(id: string, data: {
  targetStatus: string
  handleRemark?: string
  escalateToAml?: boolean
}) {
  return request.post(`/monitor/fund-anomalies/${id}/handle`, data) as Promise<FundAnomalyRow>
}

export function ackAlert(id: string) {
  return request.post(`/alert/${id}/ack`) as Promise<AlertRecordRow>
}

export function resolveAlert(id: string, remark?: string) {
  return request.post(`/alert/${id}/resolve`, { remark }) as Promise<AlertRecordRow>
}
