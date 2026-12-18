import request from './request'

export interface FinLedgerBookRow {
  id?: string
  bookCode: string
  bookName: string
  orgCode: string
  legalEntityName: string
  unifiedCreditCode?: string
  pbocOrgCode?: string
  baseCurrency?: string
  fiscalYear?: number
  accountingStandard?: string
  amlLargePersonFen?: string | number
  amlLargeInstFen?: string | number
  amlSplitWindowHours?: number
  amlDormantDays?: number
  status?: number
  remark?: string
  createTime?: string
}

export interface FinVoucherEntryRow {
  id: string
  voucherNo: string
  bookCode: string
  orgCode: string
  bizDate: string
  voucherType: string
  sourceBizNo: string
  productId?: string
  customerId?: string
  subjectCode: string
  subjectName: string
  dcFlag: 'D' | 'C'
  amount: string
  summary?: string
  postedBy?: string
  createTime: string
}

export function listLedgerBooks() {
  return request.get('/system/books') as Promise<FinLedgerBookRow[]>
}

export function getCurrentLedgerBook() {
  return request.get('/system/books/current') as Promise<FinLedgerBookRow>
}

export function saveLedgerBook(data: FinLedgerBookRow) {
  return (data.id ? request.put('/system/books', data) : request.post('/system/books', data)) as Promise<FinLedgerBookRow>
}

export function getVoucherPage(params: {
  bookCode?: string
  voucherType?: string
  beginDate?: string
  endDate?: string
  keyword?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/settlement/ledger/vouchers', { params }) as Promise<{
    total: number
    list: FinVoucherEntryRow[]
  }>
}

export function getTrialBalance(params: {
  bookCode?: string
  beginDate?: string
  endDate?: string
}) {
  return request.get('/settlement/ledger/trial-balance', { params }) as Promise<{
    bookCode: string
    totalDebitFen: string
    totalCreditFen: string
    balanced: boolean
    entryCount: number
    subjects: Array<{
      subjectCode: string
      subjectName: string
      debitTotal: number | string
      creditTotal: number | string
      netFen: number | string
      entryCount: number
    }>
  }>
}
