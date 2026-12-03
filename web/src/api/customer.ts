import request from './request'

export interface FundAccount {
  id: string
  accountNo: string
  bankName?: string
  bankAccountNo: string
  bankAccountName: string
  /** 开户行联行号 */
  bankNo?: string
  /** 余额（分），展示用 utils/money.ts fenToYuan 转元 */
  balance: string
  /** 在途冻结余额（分） */
  frozenBalance?: string
  /** 可用余额（分） */
  availableBalance?: string
  status: number
}

export interface FundTxnRow {
  id: string
  txnNo: string
  accountId: string
  customerId: string
  bizType: string
  amount: string
  beforeBalance: string
  afterBalance: string
  beforeFrozen: string
  afterFrozen: string
  orderNo?: string
  billNo?: string
  remark?: string
  createTime: string
}

export interface CustomerRow {
  id: string
  customerNo: string
  name: string
  type: number // 0 个人 1 机构
  certType: number
  certNo: string
  mobile?: string
  email?: string
  riskLevel: string
  riskExpireDate?: string
  riskAssessTime?: string
  riskExpired?: boolean
  professionalInvestor?: number
  status: number // 0 正常 1 冻结
  remark?: string
  createTime: string
  /** 余额合计（分） */
  totalBalance?: string
  totalFrozenBalance?: string
  totalAvailableBalance?: string
  fundAccounts?: FundAccount[]
}

export interface CustomerSave {
  id?: string
  name: string
  type: number
  certType: number
  certNo: string
  mobile?: string
  email?: string
  riskLevel?: string
  riskExpireDate?: string
  professionalInvestor?: number
  remark?: string
  bankAccount?: {
    bankName?: string
    /** 开户行联行号 */
    bankNo?: string
    bankAccountNo?: string
    bankAccountName?: string
  }
}

export function getCustomerPage(params: {
  pageNo: number
  pageSize: number
  keyword?: string
  type?: number
  riskLevel?: string
  status?: number
}) {
  return request.get('/customer/page', { params }) as Promise<{ total: number; list: CustomerRow[] }>
}

export function getCustomerDetail(id: string) {
  return request.get('/customer/detail', { params: { id } }) as Promise<CustomerRow>
}

export function createCustomer(data: CustomerSave) {
  return request.post('/customer/create', data) as Promise<string>
}

export function updateCustomer(data: CustomerSave) {
  return request.put('/customer/update', data)
}

export function updateCustomerStatus(id: string, status: number) {
  return request.put('/customer/status', { id, status })
}

export function rechargeFundAccount(data: { accountId: string; amount: number; remark?: string }) {
  return request.post('/customer/fund-account/recharge', data)
}

export function withdrawFundAccount(data: { accountId: string; amount: number; remark?: string }) {
  return request.post('/customer/fund-account/withdraw', data)
}

export function getFundTxnPage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  accountId?: string
}) {
  return request.get('/customer/fund-txn/page', { params }) as Promise<{ total: number; list: FundTxnRow[] }>
}
