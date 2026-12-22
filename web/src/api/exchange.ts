import request from './request'

export interface PageResult<T> {
  list: T[]
  total: string | number
}

export interface ExchangeSecurityRow {
  id: string
  exchange: string
  securityCode: string
  securityName: string
  securityType: string
  board: string
  currency: string
  settlementCycle: number
  priceLimitPct: number
  priceCagePct: number
  tickSize: number
  buyLotSize: number
  sellLotSize: number
  maxSingleQty: number
  prevClose: number
  status: number
  listDate?: string
  orgCode: string
  bookCode: string
  remark?: string
}

export interface ExchangeShareholderRow {
  id: string
  customerId: string
  customerNo?: string
  customerName?: string
  exchange: string
  shareholderNo: string
  pbuCode: string
  designatedStatus: number
  status: number
  orgCode: string
  bookCode: string
  remark?: string
  createTime?: string
}

export interface ExchangeMarketSessionRow {
  id: string
  exchange: string
  sessionCode: string
  sessionName: string
  startTime: string
  endTime: string
  allowOrder: number
  allowCancel: number
  sortOrder: number
  enabled: number
  remark?: string
}

export interface ExchangeMarketStatusResp {
  exchange: string
  date: string
  time: string
  tradingDay: boolean
  sessionCode: string
  sessionName: string
  allowOrder: boolean
  allowCancel: boolean
}

export interface ExchangeOrderRuleCheckResp {
  pass: boolean
  reason: string
  upperLimitPrice?: string | number
  lowerLimitPrice?: string | number
  estimatedAmountYuan?: string | number
}

export function getExchangeSecurityPage(params: {
  exchange?: string
  securityType?: string
  status?: number
  keyword?: string
  pageNo?: number
  pageSize?: number
}) {
  return request.get('/exchange/security/page', { params }) as Promise<PageResult<ExchangeSecurityRow>>
}

export function saveExchangeSecurity(data: Partial<ExchangeSecurityRow>) {
  return request.post('/exchange/security/save', data) as Promise<string>
}

export function updateExchangeSecurityStatus(id: string, status: number) {
  return request.put('/exchange/security/status', null, { params: { id, status } })
}

export function validateExchangeOrderRule(data: {
  securityId: string
  side: string
  price: number
  quantity: number
}) {
  return request.post('/exchange/security/validate-order', data) as Promise<ExchangeOrderRuleCheckResp>
}

export function getExchangeShareholderPage(params: {
  exchange?: string
  customerId?: string
  keyword?: string
  pageNo?: number
  pageSize?: number
}) {
  return request.get('/exchange/shareholder/page', { params }) as Promise<PageResult<ExchangeShareholderRow>>
}

export function saveExchangeShareholder(data: Partial<ExchangeShareholderRow>) {
  return request.post('/exchange/shareholder/save', data) as Promise<string>
}

export function updateExchangeShareholderStatus(id: string, status: number) {
  return request.put('/exchange/shareholder/status', null, { params: { id, status } })
}

export function listExchangeSessions(exchange?: string) {
  return request.get('/exchange/session/list', { params: { exchange } }) as Promise<ExchangeMarketSessionRow[]>
}

export function saveExchangeSession(data: Partial<ExchangeMarketSessionRow>) {
  return request.put('/exchange/session/save', data) as Promise<string>
}

export function getExchangeMarketStatus(exchange = 'SSE', atTime?: string) {
  return request.get('/exchange/session/status', { params: { exchange, atTime } }) as Promise<ExchangeMarketStatusResp>
}

export interface ExchangeQuoteRow {
  id: string
  exchange: string
  securityCode: string
  sourceCode: string
  lastPrice: number
  prevClose: number
  openPrice: number
  highPrice: number
  lowPrice: number
  upperLimit: number
  lowerLimit: number
  bid1Price: number
  bid1Vol: string | number
  bid2Price: number
  bid2Vol: string | number
  bid3Price: number
  bid3Vol: string | number
  bid4Price: number
  bid4Vol: string | number
  bid5Price: number
  bid5Vol: string | number
  ask1Price: number
  ask1Vol: string | number
  ask2Price: number
  ask2Vol: string | number
  ask3Price: number
  ask3Vol: string | number
  ask4Price: number
  ask4Vol: string | number
  ask5Price: number
  ask5Vol: string | number
  volume: string | number
  turnoverFen: string
  quoteTime: string
}

export interface ExchangePositionRow {
  id: string
  customerId: string
  customerName?: string
  shareholderId: string
  shareholderNo?: string
  exchange: string
  securityCode: string
  securityName?: string
  totalQty: string | number
  availableQty: string | number
  todayBoughtQty: string | number
  frozenSellQty: string | number
  avgCost: number
  lastPrice?: number
  marketValueFen?: string
  marketValueYuan?: string
  unrealizedPnlFen?: string
  unrealizedPnlYuan?: string
  costMethod?: string
  realizedPnlFen?: string
  realizedPnlYuan?: string
  totalFeeFen?: string
  totalFeeYuan?: string
  orgCode?: string
  bookCode?: string
}

export interface ExchangeOrderReq {
  customerId: number | string
  shareholderId: number | string
  fundAccountId?: number | string
  exchange: string
  securityCode: string
  side: 'BUY' | 'SELL'
  orderType?: string
  price: number
  qty: number
  clientReqId?: string
  bookCode?: string
}

export interface ExchangePreTradeCheckResp {
  passed: boolean
  exchange: string
  securityCode: string
  securityName?: string
  side: string
  price: number
  qty: number
  estimatedAmountFen?: string
  estimatedAmountYuan?: string
  upperLimit?: number
  lowerLimit?: number
  referencePrice?: number
  cageUpper?: number
  cageLower?: number
  fundAvailableFen?: string
  fundAvailableYuan?: string
  positionAvailableQty?: string | number
  positionTodayBoughtQty?: string | number
  sessionOpen: boolean
  sessionCode?: string
  sessionName?: string
  blacklistHit: boolean
  washTradeHit: boolean
  ruleVersionId?: string
  reasons: string[]
  riskEvidenceJson?: string
}

export interface ExchangeOrderRow {
  id: string
  orderNo: string
  clientReqId?: string
  customerId: string
  shareholderId: string
  fundAccountId?: string
  exchange: string
  securityId?: string
  securityCode: string
  securityName?: string
  side: string
  orderType: string
  price: number
  qty: string | number
  filledQty: string | number
  frozenAmountFen?: string
  frozenQty?: string | number
  status: string
  riskEvidenceJson?: string
  rejectReason?: string
  tradeDate?: string
  createTime?: string
}

export function listExchangeQuotes(params?: { exchange?: string; keyword?: string }) {
  return request.get('/exchange/quote/list', { params }) as Promise<ExchangeQuoteRow[]>
}

export function refreshExchangeQuote(securityId: string | number) {
  return request.post('/exchange/quote/refresh', null, { params: { securityId } }) as Promise<ExchangeQuoteRow>
}

export function refreshAllExchangeQuotes() {
  return request.post('/exchange/quote/refresh-all') as Promise<number>
}

export function listExchangePositions(params?: { customerId?: string | number; exchange?: string; keyword?: string }) {
  return request.get('/exchange/position/list', { params }) as Promise<ExchangePositionRow[]>
}

export function getExchangeOrderPage(params: {
  exchange?: string
  side?: string
  status?: string
  keyword?: string
  pageNo?: number
  pageSize?: number
}) {
  return request.get('/exchange/order/page', { params }) as Promise<PageResult<ExchangeOrderRow>>
}

export function preCheckExchangeOrder(data: ExchangeOrderReq) {
  return request.post('/exchange/order/pre-check', data) as Promise<ExchangePreTradeCheckResp>
}

export function submitExchangeOrder(data: ExchangeOrderReq) {
  return request.post('/exchange/order/submit', data) as Promise<ExchangeOrderRow>
}

export function cancelExchangeOrder(orderId: string | number) {
  return request.post('/exchange/order/cancel', null, { params: { orderId } })
}

export interface BrokerGatewayStatus {
  channelCode: string
  state: string
  connected: boolean
  lastHeartbeatTime: string
  sentCount: number
  reconnectCount: number
}

export interface ExchangeExecutionRow {
  id: string
  orderId: string
  orderNo: string
  brokerOrderId: string
  execId: string
  execType: string
  customerId: string
  shareholderId: string
  exchange: string
  securityCode: string
  side: string
  execPrice: number
  execQty: string | number
  execAmountFen: string
  totalFeeFen?: string
  netAmountFen?: string
  realizedPnlFen?: string
  execTime: string
}

export function getExchangeGatewayStatus() {
  return request.get('/exchange/gateway/status') as Promise<BrokerGatewayStatus>
}

export function disconnectExchangeGateway() {
  return request.post('/exchange/gateway/disconnect') as Promise<BrokerGatewayStatus>
}

export function reconnectExchangeGateway() {
  return request.post('/exchange/gateway/reconnect') as Promise<BrokerGatewayStatus>
}

export function syncExchangeOpenOrders() {
  return request.post('/exchange/execution/sync') as Promise<number>
}

export function simulateExchangeFill(orderId: string | number, execQty?: number, execPrice?: number) {
  return request.post('/exchange/execution/simulate-fill', null, { params: { orderId, execQty, execPrice } }) as Promise<ExchangeExecutionRow>
}

export function getExchangeExecutionPage(params: {
  exchange?: string
  keyword?: string
  pageNo?: number
  pageSize?: number
}) {
  return request.get('/exchange/execution/page', { params }) as Promise<PageResult<ExchangeExecutionRow>>
}

export interface ExchangeFeeBreakdown {
  execAmountFen: string | number
  commissionFen: string | number
  stampDutyFen: string | number
  transferFeeFen: string | number
  handlingFeeFen: string | number
  secMgmtFeeFen: string | number
  totalFeeFen: string | number
  netAmountFen: string | number
}

export interface ExchangePositionLotRow {
  id: string
  positionId: string
  orderNo: string
  execId: string
  buyDate: string
  origQty: string | number
  remainQty: string | number
  costPrice: number
  feeFen: string
}

export interface ExchangeClearingReconRow {
  id: string
  tradeDate: string
  settleDate: string
  exchange: string
  brokerChannel: string
  buyAmountFen: string
  sellAmountFen: string
  totalFeeFen: string
  netCashFen: string
  brokerNetCashFen: string
  diffFen: string
  orderCount: number
  execCount: number
  brokerExecCount: number
  reconStatus: string
  tPlusOneReleased: number
  remark?: string
}

export function calculateExchangeFee(params: {
  exchange?: string
  securityType?: string
  side?: string
  price: number
  qty: number
}) {
  return request.get('/exchange/clearing/fee-calc', { params }) as Promise<ExchangeFeeBreakdown>
}

export function switchExchangePositionCostMethod(positionId: string | number, costMethod: 'WEIGHTED_AVG' | 'FIFO') {
  return request.put('/exchange/position/cost-method', null, { params: { positionId, costMethod } })
}

export function listExchangePositionLots(positionId: string | number) {
  return request.get('/exchange/position/lots', { params: { positionId } }) as Promise<ExchangePositionLotRow[]>
}

export function runEodExchangeClearing(params: {
  tradeDate?: string
  exchange?: string
  brokerNetCashYuan?: number
  brokerExecCount?: number
}) {
  return request.post('/exchange/clearing/run-eod', null, { params }) as Promise<ExchangeClearingReconRow>
}

export function getExchangeClearingReconPage(params: {
  exchange?: string
  pageNo?: number
  pageSize?: number
}) {
  return request.get('/exchange/clearing/recon-page', { params }) as Promise<PageResult<ExchangeClearingReconRow>>
}

export interface ExchangeCorporateActionRow {
  id: string
  actionNo: string
  exchange: string
  securityCode: string
  securityName: string
  actionType: string
  recordDate: string
  exDate: string
  cashDivPer10: number
  bonusRatioPer10: number
  rightsRatioPer10: number
  rightsPrice: number
  holdingDaysBucket: string
  status: string
  totalCashFen: string
  totalTaxFen: string
  totalSharesAdded: string | number
  affectedPositions: number
  remark?: string
}

export interface ExchangeEtfPcfRow {
  id: string
  pcfNo: string
  tradeDate: string
  exchange: string
  etfCode: string
  etfName: string
  creationUnitShares: string | number
  estimateCashFen: string
  cashComponentFen: string
  maxCashSubRatio: number
  navPerUnit: number
  status: string
}

export interface ExchangeSpecialOrderRow {
  id: string
  bizNo: string
  bizCategory: string
  customerId: string
  shareholderId: string
  exchange: string
  securityCode: string
  securityName: string
  applyQty: string | number
  targetCode?: string
  targetQty: string | number
  convertPrice?: number
  cashDiffFen: string
  status: string
  bizDate: string
}

export function saveExchangeCorporateAction(data: Partial<ExchangeCorporateActionRow>) {
  return request.post('/exchange/corporate/save', data) as Promise<ExchangeCorporateActionRow>
}

export function listExchangeCorporateActions(params?: { exchange?: string; securityCode?: string }) {
  return request.get('/exchange/corporate/list', { params }) as Promise<ExchangeCorporateActionRow[]>
}

export function executeExchangeCorporateAction(actionId: string | number) {
  return request.post('/exchange/corporate/execute', null, { params: { actionId } }) as Promise<ExchangeCorporateActionRow>
}

export function saveExchangeEtfPcf(data: {
  tradeDate?: string
  exchange: string
  etfCode: string
  etfName?: string
  creationUnitShares: number
  estimateCashYuan?: number
  cashComponentYuan?: number
  navPerUnit?: number
}) {
  return request.post('/exchange/etf/pcf/save', data) as Promise<ExchangeEtfPcfRow>
}

export function listExchangeEtfPcfs(params?: { exchange?: string; etfCode?: string }) {
  return request.get('/exchange/etf/pcf/list', { params }) as Promise<ExchangeEtfPcfRow[]>
}

export function submitExchangeEtfOrder(data: {
  customerId: string | number
  shareholderId: string | number
  exchange: string
  etfCode: string
  bizCategory: 'ETF_CREATE' | 'ETF_REDEEM'
  basketCount: number
  cashSubAmountYuan?: number
}) {
  return request.post('/exchange/etf/order', data) as Promise<ExchangeSpecialOrderRow>
}

export function submitExchangeCbondAction(data: {
  customerId: string | number
  shareholderId: string | number
  exchange: string
  cbondCode: string
  bizCategory: 'CBOND_CONVERT' | 'CBOND_PUTBACK' | 'CBOND_REDEEM_ALERT' | 'CBOND_MATURITY'
  applyQty: number
  stockCode?: string
  actionPrice?: number
  underlyingPrice?: number
}) {
  return request.post('/exchange/cbond/action', data) as Promise<ExchangeSpecialOrderRow>
}

export function listExchangeSpecialOrders(params?: { bizCategory?: string; exchange?: string }) {
  return request.get('/exchange/special/list', { params }) as Promise<ExchangeSpecialOrderRow[]>
}
