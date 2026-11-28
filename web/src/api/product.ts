import request from './request'

export interface NavPoint {
  navDate: string
  nav: string
  navAcc: string
}

export interface ProductRow {
  id: string
  productCode: string
  name: string
  shortName?: string
  type: number // 0 股票 1 债券 2 混合 3 货币 4 指数 5 QDII
  riskLevel: string
  nav: string
  navAcc: string
  navDate?: string
  navChangePct?: string
  /** 产品规模（分） */
  scale: string
  manager?: string
  custodian?: string
  feePurchase: string
  feeRedeem: string
  feeManagement: string
  estDate?: string
  status: number // 0 正常 1 暂停申购 2 清算中
  remark?: string
  createTime: string
  /** 募集账户（缴款入金）：开户行 */
  raiseBankName?: string
  /** 募集账户（缴款入金）：账号 */
  raiseBankAccountNo?: string
  /** 募集账户（缴款入金）：户名 */
  raiseBankAccountName?: string
  /** 募集账户联行号 */
  raiseBankNo?: string
  /** 产品专户（返款出金）：开户行 */
  productBankName?: string
  /** 产品专户（返款出金）：账号 */
  productBankAccountNo?: string
  /** 产品专户（返款出金）：户名 */
  productBankAccountName?: string
  /** 产品专户联行号 */
  productBankNo?: string
  navHistory?: NavPoint[]
}

export function getProductPage(params: {
  pageNo: number
  pageSize: number
  keyword?: string
  type?: number
  status?: number
}) {
  return request.get('/product/page', { params }) as Promise<{ total: number; list: ProductRow[] }>
}

export function getProductDetail(id: string) {
  return request.get('/product/detail', { params: { id } }) as Promise<ProductRow>
}

export interface ProductSave {
  id?: string
  productCode: string
  name: string
  shortName?: string
  type: number
  riskLevel?: string
  manager?: string
  custodian?: string
  feePurchase?: string
  feeRedeem?: string
  feeManagement?: string
  estDate?: string
  remark?: string
  /** 募集账户（缴款入金）：开户行 */
  raiseBankName?: string
  /** 募集账户（缴款入金）：账号 */
  raiseBankAccountNo?: string
  /** 募集账户（缴款入金）：户名 */
  raiseBankAccountName?: string
  /** 募集账户联行号 */
  raiseBankNo?: string
  /** 产品专户（返款出金）：开户行 */
  productBankName?: string
  /** 产品专户（返款出金）：账号 */
  productBankAccountNo?: string
  /** 产品专户（返款出金）：户名 */
  productBankAccountName?: string
  /** 产品专户联行号 */
  productBankNo?: string
}

export function createProduct(data: ProductSave) {
  return request.post('/product/create', data) as Promise<string>
}

export function updateProduct(data: ProductSave) {
  return request.put('/product/update', data)
}

export function updateProductStatus(id: string, status: number) {
  return request.put('/product/status', { id, status })
}

export function addNav(data: { productId: string; navDate: string; nav: string; navAcc?: string }) {
  return request.post('/product/nav', data)
}

export function syncNav(productId?: string) {
  return request.post('/product/nav/sync', null, { params: { productId } }) as Promise<{
    source: string
    synced: number
    skipped: number
    failed: number
  }>
}
