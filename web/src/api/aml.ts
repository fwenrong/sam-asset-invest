import request from './request'

export interface AmlReportRow {
  id: string
  reportNo: string
  reportType: 'LARGE_VALUE' | 'SUSPICIOUS' | string
  featureCode: string
  bookCode: string
  orgCode: string
  pbocOrgCode?: string
  legalEntityName?: string
  reportDate: string
  customerId: string
  customerName: string
  customerType: number
  certType?: number
  certNo?: string
  accountNo?: string
  totalAmountFen: string
  txnCount: number
  riskScore: number
  reason: string
  xmlContent?: string
  xmlSha256?: string
  status: 'DRAFT' | 'EXPORTED' | 'SUBMITTED' | string
  exportNo?: string
  pbocReceiptNo?: string
  submittedBy?: string
  submittedTime?: string
  createTime: string
}

export function getAmlReportPage(params: {
  bookCode?: string
  reportType?: string
  status?: string
  beginDate?: string
  endDate?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/aml/reports', { params }) as Promise<{
    total: number
    list: AmlReportRow[]
  }>
}

export function getAmlReportDetail(id: string) {
  return request.get(`/aml/reports/${id}`) as Promise<AmlReportRow>
}

export function screenDailyAml(params: {
  reportDate?: string
  bookCode?: string
  personThresholdFen?: number
  instThresholdFen?: number
}) {
  return request.post('/aml/screen', null, { params }) as Promise<Record<string, any>>
}

export function submitAmlReceipt(id: string, receiptNo: string) {
  return request.post(`/aml/reports/${id}/submit`, { receiptNo }) as Promise<AmlReportRow>
}
