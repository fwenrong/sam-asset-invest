import request from './request'

export interface RiskRuleVersionRow {
  id: string
  ruleCode: string
  ruleName: string
  versionNo: number
  status: 'DRAFT' | 'ACTIVE' | 'RETIRED' | string
  singleOrderLimitFen?: string | null
  dailyCustLimitFen?: string | null
  defaultCoolingHours: number
  forbidCrossRisk: number
  blacklistBlockMode: 'PURCHASE_ONLY' | 'ALL' | string
  largeRedeemAlertFen: string
  effectiveFrom?: string
  publishedBy?: string
  publishedTime?: string
  remark?: string
  createTime: string
}

export interface RiskBlacklistRow {
  id: string
  blacklistNo: string
  targetType: string
  targetValue: string
  targetName?: string
  riskLevel: string
  source: string
  reason: string
  status: number
  expireTime?: string
  orgCode: string
  releasedBy?: string
  releasedTime?: string
  releaseRemark?: string
  createTime: string
}

export interface TradeRiskEvidenceRow {
  id: string
  evidenceNo: string
  orderId?: string
  orderNo?: string
  bizType: number
  customerId: string
  customerName?: string
  productId: string
  productCode?: string
  ruleVersionId?: string
  ruleVersionNo?: number
  decision: 'PASS' | 'WARN' | 'BLOCK' | string
  blacklistHit: number
  hitReason?: string
  evidenceJson: string
  evidenceSha256: string
  traceId?: string
  orgCode: string
  createTime: string
  creator: string
}

export function getActiveRiskRule(ruleCode = 'GLOBAL_TRADE_RISK') {
  return request.get('/risk-control/rules/active', { params: { ruleCode } }) as Promise<RiskRuleVersionRow>
}

export function listRiskRuleVersions(ruleCode?: string) {
  return request.get('/risk-control/rules/versions', { params: { ruleCode } }) as Promise<RiskRuleVersionRow[]>
}

export function createRiskRuleVersion(data: Partial<RiskRuleVersionRow>, publishImmediately = false) {
  return request.post('/risk-control/rules/create', data, { params: { publishImmediately } }) as Promise<RiskRuleVersionRow>
}

export function publishRiskRuleVersion(id: string) {
  return request.post(`/risk-control/rules/${id}/publish`) as Promise<RiskRuleVersionRow>
}

export function getBlacklistPage(params: {
  targetType?: string
  status?: number
  keyword?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/risk-control/blacklist/page', { params }) as Promise<{ total: number; list: RiskBlacklistRow[] }>
}

export function addBlacklist(data: Partial<RiskBlacklistRow>) {
  return request.post('/risk-control/blacklist/add', data) as Promise<RiskBlacklistRow>
}

export function releaseBlacklist(id: string, remark?: string) {
  return request.post(`/risk-control/blacklist/${id}/release`, { remark }) as Promise<RiskBlacklistRow>
}

export function getRiskEvidencePage(params: {
  decision?: string
  blacklistHit?: number
  customerId?: string
  keyword?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/risk-control/evidence/page', { params }) as Promise<{ total: number; list: TradeRiskEvidenceRow[] }>
}

export function verifyRiskEvidence(id: string) {
  return request.get(`/risk-control/evidence/${id}/verify`) as Promise<{
    id: string
    evidenceNo: string
    intact: boolean
    storedSha256: string
    computedSha256: string
  }>
}
