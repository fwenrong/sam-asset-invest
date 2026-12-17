import request from './request'

export interface TaConfirm {
  id: string
  confirmNo: string
  orderId?: string
  orderNo?: string
  bizType: number // 0 申购确认 1 赎回确认 2 红利再投
  customerId: string
  customerName: string
  productId: string
  productCode: string
  productName: string
  applyDate?: string
  confirmDate: string
  nav: string
  confirmShares: string
  /** 确认金额（分） */
  confirmAmount: string
  /** 费用（分） */
  fee?: string
  status: number // 0 有效 1 已冲正 2 红冲单
  originConfirmNo?: string
  reverseReason?: string
  reverseTime?: string
  reverseOperator?: string
}

export interface LedgerEntry {
  id: string
  customerId: string
  productId: string
  productCode: string
  bizType: number // 0 申购 1 赎回 2 再投 3 初始
  confirmNo?: string
  bizDate: string
  changeShares: string
  nav?: string
  /** 发生金额（分） */
  amount?: string
  afterShares: string
}

export function batchConfirm() {
  return request.post('/ta/batch-confirm') as Promise<{
    confirmedPurchase: number
    confirmedRedeem: number
    confirmedSwitch?: number
    registeredRecovered?: number
    failed: number
  }>
}

export function confirmSwitch(switchId: string) {
  return request.post('/ta/switch/confirm', null, { params: { switchId } }) as Promise<TaConfirm>
}

export function establishIpo(productId: string, establishDate?: string) {
  return request.post('/ta/ipo/establish', null, { params: { productId, establishDate } }) as Promise<{
    productId: string
    establishDate: string
    newStatus: number
    convertedCount: number
    failedCount: number
    totalShares: string
  }>
}

export interface RaiseSummaryResp {
  productId: string
  productCode: string
  productName: string
  status: number
  raiseStartDate?: string
  raiseEndDate?: string
  paidOrderCount: number
  paidAmountFen: string
  paidHolderCount: number
  submitOrderCount: number
  minEstablishAmount?: string
  minEstablishHolders?: number
  eligible: boolean
  shortfallReason?: string
}

export function getRaiseSummary(productId: string) {
  return request.get('/ta/ipo/raise-summary', { params: { productId } }) as Promise<RaiseSummaryResp>
}

export function failIpo(productId: string, reason?: string, refundDate?: string) {
  return request.post('/ta/ipo/fail', null, { params: { productId, reason, refundDate } }) as Promise<{
    productId: string
    refundDate: string
    newStatus: number
    cancelledSubmitCount: number
    refundedPaidCount: number
    failedCount: number
    totalRefundFen: string
    totalInterestFen: string
  }>
}

export interface LiquidationPreviewResp {
  productId: string
  productCode: string
  productName: string
  status: number
  liquidateNav: string
  holderCount: number
  totalShares: string
  estimatedPayoutFen: string
  blockingOrderCount: number
  blockingOrderNos?: string[]
  items?: Array<{
    customerId: string
    customerName: string
    shares: string
    frozenShares: string
    estimatedPayoutFen: string
  }>
}

export function initiateLiquidation(productId: string, liquidateDate?: string, reason?: string) {
  return request.post('/ta/liquidation/initiate', null, {
    params: { productId, liquidateDate, reason },
  }) as Promise<{
    productId: string
    newStatus: number
    cancelledSubmitCount: number
    failedCancelCount: number
    blockingOrderCount: number
  }>
}

export function previewLiquidation(productId: string, liquidateNav?: string | number) {
  return request.get('/ta/liquidation/preview', {
    params: { productId, liquidateNav: liquidateNav || undefined },
  }) as Promise<LiquidationPreviewResp>
}

export function submitLiquidationApproval(data: {
  productId: string
  liquidateDate?: string
  liquidateNav?: string
  reason: string
}) {
  return request.post('/ta/liquidation/submit', data)
}

export interface HugeRedeemCheckResp {
  productId: string
  tradeDate: string
  prevTotalShares: string
  redeemAppliedShares: string
  purchaseAppliedShares: string
  netRedeemShares: string
  ratio: string
  threshold: string
  policy: string
  quotaShares: string
  triggered: boolean
}

export interface HugeRedeemDecisionRow {
  id: string
  productId: string
  productCode: string
  productName: string
  tradeDate: string
  prevTotalShares: string
  redeemAppliedShares: string
  purchaseAppliedShares: string
  netRedeemShares: string
  ratio: string
  threshold: string
  policy: string
  quotaShares: string
  confirmRatio?: string
  confirmedShares?: string
  deferredShares?: string
  cancelledShares?: string
  status: string
  operator?: string
  remark?: string
}

export function checkHugeRedeem(productId: string, tradeDate?: string) {
  return request.get('/ta/huge-redeem/check', { params: { productId, tradeDate } }) as Promise<HugeRedeemCheckResp>
}

export function processHugeRedeem(productId: string, tradeDate?: string, policy?: string) {
  return request.post('/ta/huge-redeem/process', null, {
    params: { productId, tradeDate, policy },
  }) as Promise<HugeRedeemDecisionRow>
}

export function getHugeRedeemPage(params: { productId?: string; pageNo: number; pageSize: number }) {
  return request.get('/ta/huge-redeem/page', { params }) as Promise<{ total: number; list: HugeRedeemDecisionRow[] }>
}

export interface MoneyFundAccrualRow {
  id: string
  productId: string
  customerId: string
  accrualDate: string
  holdingShares: string
  profit10k: string
  sharesGain: string
  accrualMode?: string
  settledFlag?: number
  ledgerNo?: string
}

export function accrueMoneyFundUnpaidYield(productId: string, profit10k: number, yieldDate?: string, annualized7d?: number) {
  return request.post('/ta/money-fund/accrue-unpaid', null, {
    params: { productId, profit10k, yieldDate, annualized7d },
  }) as Promise<Record<string, any>>
}

export function carryForwardMoneyFundMonthly(productId: string, carryDate?: string) {
  return request.post('/ta/money-fund/carry-monthly', null, {
    params: { productId, carryDate },
  }) as Promise<Record<string, any>>
}

export function settleMoneyFundYield(productId: string, profit10k: number, yieldDate?: string, annualized7d?: number) {
  return request.post('/ta/money-fund/settle-yield', null, {
    params: { productId, profit10k, yieldDate, annualized7d },
  }) as Promise<{
    productId: string
    yieldDate: string
    profit10k: string
    annualized7d: string
    settledCount: number
    skippedCount: number
    totalGainShares: string
  }>
}

export function getMoneyFundAccruals(params: {
  productId?: string
  customerId?: string
  pageNo: number
  pageSize: number
}) {
  return request.get('/ta/money-fund/accruals', { params }) as Promise<{
    total: number
    list: MoneyFundAccrualRow[]
  }>
}

export function getConfirmPage(params: {
  pageNo: number
  pageSize: number
  customerId?: string
  productId?: string
}) {
  return request.get('/ta/confirm/page', { params }) as Promise<{ total: number; list: TaConfirm[] }>
}

export function getLedgerPage(params: { pageNo: number; pageSize: number; bizType?: number }) {
  return request.get('/ta/ledger/page', { params }) as Promise<{ total: number; list: LedgerEntry[] }>
}

export function getTodaySummary() {
  return request.get('/ta/today-summary') as Promise<{
    count: number
    shares: string
    /** 确认金额（分） */
    amount: string
    /** 费用（分） */
    fee: string
  }>
}

export function dailyCheck() {
  return request.post('/ta/daily-check') as Promise<
    Array<{ customerId: string; productId: string; ledgerShares: string; holdingShares: string }>
  >
}

/* ---------- 红冲调账与人工调账 ---------- */
export function reverseConfirm(confirmId: string, reason: string, refundCash = true) {
  return request.post('/ta/confirm/reverse', null, { params: { confirmId, reason, refundCash } }) as Promise<TaConfirm>
}

export function manualAdjustLedger(data: {
  customerId: string
  productId: string
  deltaShares: number
  deltaAmountFen?: number
  nav?: number
  reason: string
}) {
  return request.post('/ta/ledger/adjust', data) as Promise<TaConfirm>
}

/* ---------- 产品管理费/托管费日计提 ---------- */
export interface FeeAccrualRow {
  id: string
  productId: string
  productCode: string
  productName: string
  accrualDate: string
  totalShares: string
  nav: string
  aumFen: string
  managementFeeRate: string
  custodianFeeRate: string
  salesServiceFeeRate?: string
  managementFeeFen: string
  custodianFeeFen: string
  salesServiceFeeFen?: string
  totalFeeFen: string
  status: string
  settlementBillNo?: string
  settledTime?: string
}

export function runFeeAccrual(accrualDate?: string, productId?: string) {
  return request.post('/ta/fee-accrual/run', null, { params: { accrualDate, productId } }) as Promise<{
    accrualDate: string
    accruedCount: number
    skippedCount: number
    snapshotUsedCount?: number
    totalMgmtFeeFen: string
    totalCustodianFeeFen: string
    totalSalesServiceFeeFen?: string
    totalFeeFen: string
  }>
}

export function settleProductFees(params: {
  productId?: string
  periodType?: string
  periodValue?: string
  startDate?: string
  endDate?: string
}) {
  return request.post('/ta/fee-accrual/settle', null, { params }) as Promise<{
    startDate: string
    endDate: string
    billCount: number
    accrualRowsBound: number
    totalAmountFen: string
    bills: any[]
  }>
}

export function getFeeAccrualPage(params: { productId?: string; accrualDate?: string; pageNo: number; pageSize: number }) {
  return request.get('/ta/fee-accrual/page', { params }) as Promise<{ total: number; list: FeeAccrualRow[] }>
}

/* ---------- 日终批处理定时调度链路 ---------- */
export interface EodBatchLogRow {
  id: string
  batchNo: string
  bizDate: string
  stepCode: string
  triggerType: string
  status: string
  processedCount: number
  successCount: number
  failedCount: number
  summary?: string
  costMs: number
  operator: string
  createTime: string
}

export function runEodStep(stepCode: string, bizDate?: string, timeoutHours?: number) {
  return request.post('/ta/eod/run-step', null, { params: { stepCode, bizDate, timeoutHours } }) as Promise<EodBatchLogRow>
}

export function runFullEod(bizDate?: string, timeoutHours?: number) {
  return request.post('/ta/eod/run-full', null, { params: { bizDate, timeoutHours } }) as Promise<{
    overall: EodBatchLogRow
    steps: EodBatchLogRow[]
  }>
}

export function getEodLogs(params: { bizDate?: string; stepCode?: string; pageNo: number; pageSize: number }) {
  return request.get('/ta/eod/logs', { params }) as Promise<{ total: number; list: EodBatchLogRow[] }>
}

/* ---------- 中登 OFD 报盘 ---------- */
export interface OfdExchangeLogRow {
  id: string
  batchNo: string
  fileType: string
  direction: string
  formatType?: string
  channelMode?: string
  fileName: string
  bizDate: string
  recordCount: number
  successCount: number
  failedCount: number
  status: string
  checksum?: string
  contentPreview?: string
  operator: string
  createTime: string
}

export interface OfdExportResp {
  batchNo: string
  fileType?: string
  formatType?: string
  fileName: string
  bizDate: string
  recordCount: number
  byteSize?: number
  checksum?: string
  checksum16?: string
  content: string
  contentBase64?: string
}

export interface OfdImportResp {
  batchNo: string
  fileName: string
  formatType?: string
  recordCount: number
  successCount: number
  failedCount: number
  status: string
  errors: string[]
}

export function exportApplyOfd(tradeDate?: string, format = 'PIPE') {
  return request.post('/ta/ofd/export-apply', null, { params: { tradeDate, format } }) as Promise<OfdExportResp>
}

export function exportConfirmOfd(confirmDate?: string, format = 'PIPE') {
  return request.post('/ta/ofd/export-confirm', null, { params: { confirmDate, format } }) as Promise<OfdExportResp>
}

export function importConfirmOfd(data: { fileName?: string; content: string }) {
  return request.post('/ta/ofd/import-confirm', data) as Promise<OfdImportResp>
}

export function getOfdLogs(params: { fileType?: string; direction?: string; pageNo: number; pageSize: number }) {
  return request.get('/ta/ofd/logs', { params }) as Promise<{ total: number; list: OfdExchangeLogRow[] }>
}

export function exportDividendOfd(dividendDate?: string, productId?: string, format = 'PIPE') {
  return request.post('/ta/ofd/export-dividend', null, { params: { dividendDate, productId, format } }) as Promise<OfdExportResp>
}

export function reconcileHoldingOfd(data: { fileName?: string; content: string }) {
  return request.post('/ta/ofd/reconcile-holding', data) as Promise<{
    batchNo: string
    fileName: string
    formatType?: string
    recordCount: number
    matchedCount: number
    mismatchCount: number
    status: string
    discrepancies: any[]
  }>
}

export function exportAccountOfd(actionType = 'OPEN', bizDate?: string, format = 'FIXED_GBK') {
  return request.post('/ta/ofd/account/export', null, { params: { actionType, bizDate, format } }) as Promise<OfdExportResp & { actionType?: string }>
}

export function importAccountConfirmOfd(data: { fileName?: string; content: string }) {
  return request.post('/ta/ofd/account/import', data) as Promise<OfdImportResp>
}

export function exportNavParamOfd(navDate?: string, format = 'FIXED_GBK') {
  return request.post('/ta/ofd/nav/export', null, { params: { navDate, format } }) as Promise<OfdExportResp>
}

export function importNavParamOfd(data: { fileName?: string; content: string }) {
  return request.post('/ta/ofd/nav/import', data) as Promise<OfdImportResp>
}

export function exportDividendParamOfd(bizDate?: string, productId?: string, format = 'FIXED_GBK') {
  return request.post('/ta/ofd/dividend-param/export', null, { params: { bizDate, productId, format } }) as Promise<OfdExportResp>
}

export function importDividendParamOfd(data: { fileName?: string; content: string }) {
  return request.post('/ta/ofd/dividend-param/import', data) as Promise<OfdImportResp>
}

export function buildOfdIndex(data: { bizDate?: string; format?: string; entries: any[] }) {
  return request.post('/ta/ofd/index/build', data) as Promise<OfdExportResp>
}

export function getOfdSftpStatus() {
  return request.get('/ta/ofd/sftp/status') as Promise<{
    enabled: boolean
    mode: string
    host: string
    port: number
    uploadDir: string
    downloadDir: string
    archiveDir: string
    autoFormat: string
    sendCron: string
    receiveCron: string
    reachable: boolean
    pendingDownloadCount: number
    pendingDownloadFiles: string[]
    statusMessage?: string
  }>
}

export function pushOfdSftp(params?: { bizDate?: string; format?: string; includeA1?: boolean; include01?: boolean; include03?: boolean }) {
  return request.post('/ta/ofd/sftp/push', null, { params }) as Promise<Record<string, any>>
}

export function pullOfdSftp() {
  return request.post('/ta/ofd/sftp/pull') as Promise<Record<string, any>>
}

export function dispatchOfdApply(tradeDate?: string, endpoint?: string) {
  return request.post('/ta/ofd/dispatch', null, { params: { tradeDate, endpoint } }) as Promise<Record<string, any>>
}
