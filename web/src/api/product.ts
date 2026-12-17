import request from './request'

export interface NavPoint {
  navDate: string
  nav: string
  navAcc: string
  sourceCode?: string
  version?: number
  correctedFlag?: number
  correctionReason?: string
}

export interface ProductFeeTier {
  id?: string
  bizType: number // 0 申购金额阶梯 1 赎回持有期阶梯
  thresholdMin: number
  thresholdMax?: number | null
  feeRate: string | number
  isPunitive?: number
  remark?: string
}

export interface ProductRow {
  id: string
  productCode: string
  name: string
  shortName?: string
  type: number // 0 股票 1 债券 2 混合 3 货币 4 指数 5 QDII
  shareClass?: string
  riskLevel: string
  forbidMismatch?: number
  coolingPeriodHours?: number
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
  feeCustodian?: string
  feeSalesService?: string
  minPurchaseAmount?: string
  minAddPurchaseAmount?: string
  maxSinglePurchaseAmount?: string | null
  dailyPurchaseLimit?: string | null
  maxHoldingAmount?: string | null
  minRedeemShares?: string
  minHoldingShares?: string
  estDate?: string
  raiseStartDate?: string
  raiseEndDate?: string
  closedEndDate?: string
  raiseInterestRate?: string
  minEstablishAmount?: string
  minEstablishHolders?: number
  raiseFailReason?: string
  liquidateDate?: string
  liquidateReason?: string
  hugeRedeemEnabled?: number
  hugeRedeemThreshold?: string
  hugeRedeemPolicy?: string
  quickRedeemEnabled?: number
  quickRedeemDailyLimit?: string
  quickRedeemAdvanceMax?: string
  quickRedeemAdvanceBalance?: string
  profit10k?: string
  annualized7d?: string
  status: number // 0 正常 1 暂停申购 2 清算中 3 募集中 4 封闭期 5 募集失败 6 已清盘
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
  feeTiers?: ProductFeeTier[]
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
  shareClass?: string
  riskLevel?: string
  status?: number
  coolingPeriodHours?: number
  raiseStartDate?: string
  raiseEndDate?: string
  closedEndDate?: string
  raiseInterestRate?: string
  minEstablishAmount?: number
  minEstablishHolders?: number
  hugeRedeemEnabled?: number
  hugeRedeemThreshold?: string
  hugeRedeemPolicy?: string
  quickRedeemEnabled?: number
  quickRedeemDailyLimit?: number
  quickRedeemAdvanceMax?: number
  quickRedeemAdvanceBalance?: number
  manager?: string
  custodian?: string
  feePurchase?: string
  feeRedeem?: string
  feeManagement?: string
  feeCustodian?: string
  feeSalesService?: string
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

export interface ProductRulesSave {
  productId: string
  forbidMismatch: number
  coolingPeriodHours?: number
  minPurchaseAmount: number
  minAddPurchaseAmount: number
  maxSinglePurchaseAmount?: number | null
  dailyPurchaseLimit?: number | null
  maxHoldingAmount?: number | null
  minRedeemShares: number
  minHoldingShares: number
  raiseStartDate?: string
  raiseEndDate?: string
  closedEndDate?: string
  raiseInterestRate?: number
  minEstablishAmount?: number | null
  minEstablishHolders?: number | null
  hugeRedeemEnabled?: number
  hugeRedeemThreshold?: number
  hugeRedeemPolicy?: string
  quickRedeemEnabled?: number
  quickRedeemDailyLimit?: number | null
  quickRedeemAdvanceMax?: number | null
  quickRedeemAdvanceBalance?: number | null
  feeTiers: ProductFeeTier[]
}

export function getFeeTiers(productId: string) {
  return request.get('/product/fee-tiers', { params: { productId } }) as Promise<ProductFeeTier[]>
}

export function saveProductRules(data: ProductRulesSave) {
  return request.put('/product/rules', data)
}

export function addNav(data: { productId: string; navDate: string; nav: string; navAcc?: string }) {
  return request.post('/product/nav', data)
}

export function syncNav(productId?: string, channel?: string) {
  return request.post('/product/nav/sync', null, { params: { productId, channel } }) as Promise<{
    source: string
    synced: number
    skipped: number
    failed: number
    channelHits?: Record<string, number>
  }>
}

export interface NavChannelItem {
  code: string
  displayName: string
  enabled: boolean
  endpoint: string
  priority?: number | null
  lastStatus: string
  lastDetail?: string | null
  lastCheckTime?: string | null
}

export interface NavChannelsOverview {
  provider: string
  channels: string[]
  fallbackToMock: boolean
  timeoutSeconds: number
  valuationFileEnabled: boolean
  valuationFileLocation: string
  items: NavChannelItem[]
}

export function getNavChannels() {
  return request.get('/product/nav/channels') as Promise<NavChannelsOverview>
}

export function updateNavChannelConfig(data: {
  provider?: string
  channels?: string[]
  fallbackToMock?: boolean
  valuationFileEnabled?: boolean
  valuationFileLocation?: string
}) {
  return request.put('/product/nav/channels/config', data) as Promise<NavChannelsOverview>
}

export interface NavCorrectionPreview {
  productId: string
  productCode: string
  productName: string
  navDate: string
  oldNav: string
  newNav: string
  oldVersion: number
  affectedOrderCount: number
  totalShareDelta: string
  totalPayoutDeltaFen: number
  items: Array<{
    confirmNo: string
    orderNo?: string
    customerName: string
    bizType: number
    impactType: string
    oldShares: string
    newShares: string
    holdingShareDelta: string
    payoutDeltaFen: number
  }>
}

export function previewNavCorrection(params: { productId: string; navDate: string; newNav: string }) {
  return request.get('/product/nav/correct/preview', { params }) as Promise<NavCorrectionPreview>
}

export function submitNavCorrection(data: {
  productId: string
  navDate: string
  newNav: string
  newNavAcc?: string
  reason: string
}) {
  return request.post('/product/nav/correct', data)
}

export function getNavCorrectionPage(params: { productId?: string; pageNo: number; pageSize: number }) {
  return request.get('/product/nav/corrections', { params }) as Promise<{ total: number; list: any[] }>
}
