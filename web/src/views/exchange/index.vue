<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { getCustomerPage, type CustomerRow } from '@/api/customer'
import {
  calculateExchangeFee,
  cancelExchangeOrder,
  disconnectExchangeGateway,
  executeExchangeCorporateAction,
  getExchangeClearingReconPage,
  getExchangeExecutionPage,
  getExchangeGatewayStatus,
  getExchangeMarketStatus,
  getExchangeOrderPage,
  getExchangeSecurityPage,
  getExchangeShareholderPage,
  listExchangeCorporateActions,
  listExchangeEtfPcfs,
  listExchangePositionLots,
  listExchangePositions,
  listExchangeQuotes,
  listExchangeSessions,
  listExchangeSpecialOrders,
  preCheckExchangeOrder,
  reconnectExchangeGateway,
  refreshAllExchangeQuotes,
  runEodExchangeClearing,
  saveExchangeCorporateAction,
  saveExchangeEtfPcf,
  saveExchangeSecurity,
  saveExchangeSession,
  saveExchangeShareholder,
  simulateExchangeFill,
  submitExchangeCbondAction,
  submitExchangeEtfOrder,
  submitExchangeOrder,
  switchExchangePositionCostMethod,
  syncExchangeOpenOrders,
  updateExchangeSecurityStatus,
  updateExchangeShareholderStatus,
  validateExchangeOrderRule,
  type BrokerGatewayStatus,
  type ExchangeClearingReconRow,
  type ExchangeCorporateActionRow,
  type ExchangeEtfPcfRow,
  type ExchangeExecutionRow,
  type ExchangeFeeBreakdown,
  type ExchangeMarketSessionRow,
  type ExchangeMarketStatusResp,
  type ExchangeOrderReq,
  type ExchangeOrderRow,
  type ExchangeOrderRuleCheckResp,
  type ExchangePositionLotRow,
  type ExchangePositionRow,
  type ExchangePreTradeCheckResp,
  type ExchangeQuoteRow,
  type ExchangeSecurityRow,
  type ExchangeShareholderRow,
  type ExchangeSpecialOrderRow,
} from '@/api/exchange'

const userStore = useUserStore()
const route = useRoute()
const router = useRouter()

type TabKey = 'security' | 'shareholder' | 'session' | 'quote' | 'order' | 'execution' | 'clearing' | 'corporate'
const TAB_MAP: Record<string, TabKey> = {
  security: 'security',
  shareholder: 'shareholder',
  session: 'session',
  quote: 'quote',
  order: 'order',
  execution: 'execution',
  clearing: 'clearing',
  corporate: 'corporate',
}
const activeTab = ref<TabKey>(TAB_MAP[String(route.query.tab || '')] ?? 'security')
watch(() => route.query.tab, (val) => {
  const k = TAB_MAP[String(val || '')]
  if (k) activeTab.value = k
})
watch(activeTab, (val) => {
  if (route.query.tab !== val) {
    router.replace({ query: { ...route.query, tab: val } })
  }
})

const EXCHANGE_LABELS: Record<string, string> = { SSE: '上交所', SZSE: '深交所', BSE: '北交所' }
const SEC_TYPE_LABELS: Record<string, string> = { STOCK: '股票', ETF: 'ETF', LOF: 'LOF', BOND: '债券', CBOND: '可转债' }
const BOARD_LABELS: Record<string, string> = {
  MAIN: '主板', STAR: '科创板', CHINEXT: '创业板', BSE: '北交所', FUND: '场内基金', BOND: '债券',
}

/* ---------- 盘中实时状态 ---------- */
const marketExchange = ref('SSE')
const marketStatus = ref<ExchangeMarketStatusResp | null>(null)
async function loadMarketStatus() {
  marketStatus.value = await getExchangeMarketStatus(marketExchange.value)
}

/* ---------- 1. 证券主数据 ---------- */
const secLoading = ref(false)
const secRows = ref<ExchangeSecurityRow[]>([])
const secTotal = ref(0)
const secQuery = reactive({ exchange: '', securityType: '', status: undefined as number | undefined, keyword: '', pageNo: 1, pageSize: 10 })

async function loadSecurities() {
  secLoading.value = true
  try {
    const res = await getExchangeSecurityPage({
      exchange: secQuery.exchange || undefined,
      securityType: secQuery.securityType || undefined,
      status: secQuery.status,
      keyword: secQuery.keyword || undefined,
      pageNo: secQuery.pageNo,
      pageSize: secQuery.pageSize,
    })
    secRows.value = res.list
    secTotal.value = Number(res.total)
  } finally {
    secLoading.value = false
  }
}

const secDialogVisible = ref(false)
const secSaving = ref(false)
const secForm = reactive<Partial<ExchangeSecurityRow>>({
  exchange: 'SSE', securityCode: '', securityName: '', securityType: 'STOCK', board: 'MAIN',
  settlementCycle: 1, priceLimitPct: 0.1, priceCagePct: 0.02, tickSize: 0.01,
  buyLotSize: 100, sellLotSize: 1, maxSingleQty: 1000000, prevClose: 10, status: 0, remark: '',
})

function openCreateSec() {
  Object.assign(secForm, {
    id: undefined, exchange: 'SSE', securityCode: '', securityName: '', securityType: 'STOCK', board: 'MAIN',
    settlementCycle: 1, priceLimitPct: 0.1, priceCagePct: 0.02, tickSize: 0.01,
    buyLotSize: 100, sellLotSize: 1, maxSingleQty: 1000000, prevClose: 10, status: 0, remark: '',
  })
  secDialogVisible.value = true
}

function openEditSec(row: ExchangeSecurityRow) {
  Object.assign(secForm, {
    ...row,
    priceLimitPct: Number(row.priceLimitPct),
    priceCagePct: Number(row.priceCagePct),
    tickSize: Number(row.tickSize),
    prevClose: Number(row.prevClose),
  })
  secDialogVisible.value = true
}

async function onSaveSec() {
  if (!secForm.securityCode?.trim() || !secForm.securityName?.trim()) {
    ElMessage.warning('请填写证券代码与简称')
    return
  }
  secSaving.value = true
  try {
    await saveExchangeSecurity(secForm)
    ElMessage.success('证券主数据已保存')
    secDialogVisible.value = false
    await loadSecurities()
  } finally {
    secSaving.value = false
  }
}

async function onToggleSecStatus(row: ExchangeSecurityRow, next: number) {
  const label = next === 0 ? '复牌' : next === 1 ? '停牌' : '退市'
  try {
    await ElMessageBox.confirm(`确认将「${row.securityCode} ${row.securityName}」变更为 ${label}？`, '变更证券状态', { type: 'warning' })
  } catch (err) {
    if (err === 'cancel' || err === 'close') return
    throw err
  }
  await updateExchangeSecurityStatus(row.id, next)
  ElMessage.success(`已变更为${label}`)
  await loadSecurities()
}

/* ---------- 申报规则试算 ---------- */
const checkDialogVisible = ref(false)
const checkSec = ref<ExchangeSecurityRow | null>(null)
const checkForm = reactive({ side: 'BUY', price: 0, quantity: 100 })
const checkResult = ref<ExchangeOrderRuleCheckResp | null>(null)

function openCheckDialog(row: ExchangeSecurityRow) {
  checkSec.value = row
  checkForm.side = 'BUY'
  checkForm.price = Number(row.prevClose)
  checkForm.quantity = row.buyLotSize
  checkResult.value = null
  checkDialogVisible.value = true
}

async function onRunRuleCheck() {
  if (!checkSec.value) return
  checkResult.value = await validateExchangeOrderRule({
    securityId: checkSec.value.id,
    side: checkForm.side,
    price: checkForm.price,
    quantity: checkForm.quantity,
  })
}

/* ---------- 2. 股东账户与交易单元 ---------- */
const shLoading = ref(false)
const shRows = ref<ExchangeShareholderRow[]>([])
const shTotal = ref(0)
const shQuery = reactive({ exchange: '', keyword: '', pageNo: 1, pageSize: 10 })
const customers = ref<CustomerRow[]>([])

async function loadShareholders() {
  shLoading.value = true
  try {
    const res = await getExchangeShareholderPage({
      exchange: shQuery.exchange || undefined,
      keyword: shQuery.keyword || undefined,
      pageNo: shQuery.pageNo,
      pageSize: shQuery.pageSize,
    })
    shRows.value = res.list
    shTotal.value = Number(res.total)
  } finally {
    shLoading.value = false
  }
}

const shDialogVisible = ref(false)
const shForm = reactive<Partial<ExchangeShareholderRow>>({
  customerId: '', exchange: 'SSE', shareholderNo: '', pbuCode: '38001', designatedStatus: 1, status: 0, remark: '',
})

async function openCreateSh() {
  if (customers.value.length === 0) {
    customers.value = (await getCustomerPage({ pageNo: 1, pageSize: 200 })).list
  }
  Object.assign(shForm, { id: undefined, customerId: '', exchange: 'SSE', shareholderNo: '', pbuCode: '38001', designatedStatus: 1, status: 0, remark: '' })
  shDialogVisible.value = true
}

function openEditSh(row: ExchangeShareholderRow) {
  Object.assign(shForm, { ...row })
  shDialogVisible.value = true
}

async function onSaveSh() {
  if (!shForm.customerId || !shForm.shareholderNo?.trim() || !shForm.pbuCode?.trim()) {
    ElMessage.warning('请选择客户并填写股东代码与交易单元')
    return
  }
  await saveExchangeShareholder(shForm)
  ElMessage.success('股东账户已保存')
  shDialogVisible.value = false
  await loadShareholders()
}

async function onToggleShStatus(row: ExchangeShareholderRow) {
  const next = row.status === 0 ? 1 : 0
  try {
    await ElMessageBox.confirm(`确认${next === 1 ? '冻结' : '解冻'}股东账户 ${row.shareholderNo}？`, '提示', { type: 'warning' })
  } catch (err) {
    if (err === 'cancel' || err === 'close') return
    throw err
  }
  await updateExchangeShareholderStatus(row.id, next)
  ElMessage.success(next === 1 ? '已冻结' : '已解冻')
  await loadShareholders()
}

/* ---------- 3. 交易所盘中时段 ---------- */
const sessLoading = ref(false)
const sessExchange = ref('')
const sessRows = ref<ExchangeMarketSessionRow[]>([])

async function loadSessions() {
  sessLoading.value = true
  try {
    sessRows.value = await listExchangeSessions(sessExchange.value || undefined)
  } finally {
    sessLoading.value = false
  }
}

const sessDialogVisible = ref(false)
const sessForm = reactive<Partial<ExchangeMarketSessionRow>>({})

function openEditSession(row: ExchangeMarketSessionRow) {
  Object.assign(sessForm, { ...row })
  sessDialogVisible.value = true
}

async function onSaveSession() {
  await saveExchangeSession(sessForm)
  ElMessage.success('盘中时段配置已保存')
  sessDialogVisible.value = false
  await Promise.all([loadSessions(), loadMarketStatus()])
}

/* ---------- 4. 实时行情与五档盘口 ---------- */
const quoteLoading = ref(false)
const quoteExchange = ref('')
const quoteKeyword = ref('')
const quoteRows = ref<ExchangeQuoteRow[]>([])
const selectedQuote = ref<ExchangeQuoteRow | null>(null)

async function loadQuotes() {
  quoteLoading.value = true
  try {
    quoteRows.value = await listExchangeQuotes({
      exchange: quoteExchange.value || undefined,
      keyword: quoteKeyword.value || undefined,
    })
    if (!selectedQuote.value && quoteRows.value.length > 0) {
      selectedQuote.value = quoteRows.value[0]
    } else if (selectedQuote.value) {
      const updated = quoteRows.value.find(
        (q) => q.exchange === selectedQuote.value?.exchange && q.securityCode === selectedQuote.value?.securityCode,
      )
      if (updated) selectedQuote.value = updated
    }
  } finally {
    quoteLoading.value = false
  }
}

async function onRefreshAllQuotes() {
  const cnt = await refreshAllExchangeQuotes()
  ElMessage.success(`已刷新 ${cnt} 只证券实时行情快照`)
  await Promise.all([loadQuotes(), loadPositions()])
}

/* ---------- 5. 盘前风控与委托 ---------- */
const posLoading = ref(false)
const posRows = ref<ExchangePositionRow[]>([])
async function loadPositions() {
  posLoading.value = true
  try {
    posRows.value = await listExchangePositions()
  } finally {
    posLoading.value = false
  }
}

const orderLoading = ref(false)
const orderRows = ref<ExchangeOrderRow[]>([])
const orderTotal = ref(0)
const orderQuery = reactive({ exchange: '', side: '', status: '', keyword: '', pageNo: 1, pageSize: 10 })
async function loadOrders() {
  orderLoading.value = true
  try {
    const res = await getExchangeOrderPage({
      exchange: orderQuery.exchange || undefined,
      side: orderQuery.side || undefined,
      status: orderQuery.status || undefined,
      keyword: orderQuery.keyword || undefined,
      pageNo: orderQuery.pageNo,
      pageSize: orderQuery.pageSize,
    })
    orderRows.value = res.list
    orderTotal.value = Number(res.total)
  } finally {
    orderLoading.value = false
  }
}

const orderForm = reactive<ExchangeOrderReq>({
  customerId: '',
  shareholderId: '',
  exchange: 'SSE',
  securityCode: '600519',
  side: 'BUY',
  orderType: 'LIMIT',
  price: 1520,
  qty: 100,
})
const preCheckResp = ref<ExchangePreTradeCheckResp | null>(null)
const orderSubmitting = ref(false)

function fillOrderFromPosition(row: ExchangePositionRow, side: 'BUY' | 'SELL') {
  orderForm.customerId = row.customerId
  orderForm.shareholderId = row.shareholderId
  orderForm.exchange = row.exchange
  orderForm.securityCode = row.securityCode
  orderForm.side = side
  if (row.lastPrice) orderForm.price = Number(row.lastPrice)
  orderForm.qty = side === 'SELL' ? Math.min(Number(row.availableQty || 100), 100) || 100 : 100
  preCheckResp.value = null
}

async function onPreCheckOrder() {
  if (!orderForm.customerId || !orderForm.shareholderId) {
    ElMessage.warning('请先选择或填写客户ID与股东账户ID')
    return
  }
  preCheckResp.value = await preCheckExchangeOrder(orderForm)
}

async function onSubmitOrder() {
  if (!orderForm.customerId || !orderForm.shareholderId) {
    ElMessage.warning('请先选择或填写客户ID与股东账户ID')
    return
  }
  orderSubmitting.value = true
  try {
    const res = await submitExchangeOrder({
      ...orderForm,
      clientReqId: `WEB-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    })
    ElMessage.success(`委托提交成功：${res.orderNo}`)
    preCheckResp.value = null
    await Promise.all([loadOrders(), loadPositions()])
  } finally {
    orderSubmitting.value = false
  }
}

async function onCancelOrder(row: ExchangeOrderRow) {
  await ElMessageBox.confirm(`确认撤销委托单 ${row.orderNo}（${row.securityCode} ${row.side} ${row.qty}股）？`, '撤单确认', { type: 'warning' })
  await cancelExchangeOrder(row.id)
  ElMessage.success('委托已撤销，资金/持仓已解冻')
  await Promise.all([loadOrders(), loadPositions()])
}

/* ---------- 6. 报盘与成交回报 ---------- */
const gwStatus = ref<BrokerGatewayStatus | null>(null)
const execLoading = ref(false)
const execRows = ref<ExchangeExecutionRow[]>([])
const execTotal = ref(0)
const execQuery = reactive({ exchange: '', keyword: '', pageNo: 1, pageSize: 10 })

async function loadGatewayStatus() {
  gwStatus.value = await getExchangeGatewayStatus()
}

async function loadExecutions() {
  execLoading.value = true
  try {
    const res = await getExchangeExecutionPage({
      exchange: execQuery.exchange || undefined,
      keyword: execQuery.keyword || undefined,
      pageNo: execQuery.pageNo,
      pageSize: execQuery.pageSize,
    })
    execRows.value = res.list
    execTotal.value = Number(res.total)
  } finally {
    execLoading.value = false
  }
}

async function onDisconnectGw() {
  gwStatus.value = await disconnectExchangeGateway()
  ElMessage.warning('已模拟报盘通道断线，新委托将保留 PENDING_NEW')
}

async function onReconnectGw() {
  gwStatus.value = await reconnectExchangeGateway()
  ElMessage.success('报盘通道已重连并完成未结委托同步')
  await Promise.all([loadOrders(), loadExecutions()])
}

async function onSyncOpenOrders() {
  const cnt = await syncExchangeOpenOrders()
  ElMessage.success(`已同步 ${cnt} 条未结委托状态`)
  await Promise.all([loadOrders(), loadExecutions()])
}

async function onSimulateFill(row: ExchangeOrderRow, ratio: number) {
  const rem = Number(row.qty) - Number(row.filledQty || 0)
  if (rem <= 0) return
  const fillQty = ratio >= 1 ? rem : Math.max(1, Math.floor(rem * ratio))
  await simulateExchangeFill(row.id, fillQty, Number(row.price))
  ElMessage.success(`已触发成交回报：${row.orderNo} 成交 ${fillQty} 股`)
  await Promise.all([loadOrders(), loadPositions(), loadExecutions()])
}

/* ---------- 7. 成本核算与交收清算 ---------- */
const feeForm = reactive({ exchange: 'SSE', securityType: 'STOCK', side: 'SELL', price: 10, qty: 10000 })
const feeResult = ref<ExchangeFeeBreakdown | null>(null)
async function onCalcFee() {
  feeResult.value = await calculateExchangeFee(feeForm)
}

const lotsDialogVisible = ref(false)
const lotRows = ref<ExchangePositionLotRow[]>([])
async function onViewLots(row: ExchangePositionRow) {
  lotRows.value = await listExchangePositionLots(row.id)
  lotsDialogVisible.value = true
}

async function onSwitchCostMethod(row: ExchangePositionRow) {
  const next = row.costMethod === 'FIFO' ? 'WEIGHTED_AVG' : 'FIFO'
  await switchExchangePositionCostMethod(row.id, next)
  ElMessage.success(`已切换 ${row.securityCode} 成本核算口径为 ${next}`)
  await loadPositions()
}

const eodForm = reactive({
  tradeDate: new Date().toISOString().slice(0, 10),
  exchange: 'SSE',
  brokerNetCashYuan: undefined as number | undefined,
  brokerExecCount: undefined as number | undefined,
})
const reconLoading = ref(false)
const reconRows = ref<ExchangeClearingReconRow[]>([])
async function loadRecons() {
  reconLoading.value = true
  try {
    const res = await getExchangeClearingReconPage({ pageNo: 1, pageSize: 20 })
    reconRows.value = res.list
  } finally {
    reconLoading.value = false
  }
}

async function onRunEodClearing() {
  const res = await runEodExchangeClearing(eodForm)
  ElMessage.success(`日终对账完成：${res.reconStatus}（差异 ${((Number(res.diffFen || 0)) / 100).toFixed(2)} 元）`)
  await Promise.all([loadRecons(), loadPositions()])
}

/* ---------- 8. 公司行动与特色业务 ---------- */
const caRows = ref<ExchangeCorporateActionRow[]>([])
const pcfRows = ref<ExchangeEtfPcfRow[]>([])
const specialRows = ref<ExchangeSpecialOrderRow[]>([])

const caForm = reactive({
  exchange: 'SSE',
  securityCode: '600036',
  actionType: 'DIVIDEND',
  recordDate: new Date().toISOString().slice(0, 10),
  exDate: new Date().toISOString().slice(0, 10),
  cashDivPer10: 10,
  bonusRatioPer10: 0,
  rightsRatioPer10: 0,
  rightsPrice: 0,
  holdingDaysBucket: '1M_1Y',
})

const etfForm = reactive({
  customerId: '',
  shareholderId: '',
  exchange: 'SSE',
  etfCode: '951300',
  bizCategory: 'ETF_CREATE' as 'ETF_CREATE' | 'ETF_REDEEM',
  basketCount: 1,
  cashSubAmountYuan: 0,
})

const cbondForm = reactive({
  customerId: '',
  shareholderId: '',
  exchange: 'SSE',
  cbondCode: '113050',
  bizCategory: 'CBOND_CONVERT' as 'CBOND_CONVERT' | 'CBOND_PUTBACK' | 'CBOND_REDEEM_ALERT' | 'CBOND_MATURITY',
  applyQty: 10,
  stockCode: '600036',
  actionPrice: 15,
  underlyingPrice: 18,
})

async function loadSpecialBizData() {
  const [cas, pcfs, sps] = await Promise.all([
    listExchangeCorporateActions(),
    listExchangeEtfPcfs(),
    listExchangeSpecialOrders(),
  ])
  caRows.value = cas
  pcfRows.value = pcfs
  specialRows.value = sps
}

async function onSaveCorporateAction() {
  await saveExchangeCorporateAction(caForm)
  ElMessage.success('公司行动公告已发布')
  await loadSpecialBizData()
}

async function onExecuteCorporateAction(row: ExchangeCorporateActionRow) {
  await executeExchangeCorporateAction(row.id)
  ElMessage.success(`公司行动 ${row.actionNo} 已完成 XD/XR 除权除息与税后派发`)
  await Promise.all([loadSpecialBizData(), loadPositions(), loadSecurities()])
}

async function onPublishSamplePcf() {
  await saveExchangeEtfPcf({
    exchange: 'SSE',
    etfCode: etfForm.etfCode,
    creationUnitShares: 1000000,
    estimateCashYuan: 1000,
    cashComponentYuan: 1200,
    navPerUnit: 3.85,
  })
  ElMessage.success('已发布今日 ETF PCF 清单')
  await loadSpecialBizData()
}

async function onSubmitEtfOrder() {
  if (!etfForm.customerId || !etfForm.shareholderId) {
    ElMessage.warning('请先选择股东账户')
    return
  }
  const res = await submitExchangeEtfOrder(etfForm)
  ElMessage.success(`ETF 申赎申报成功：${res.bizNo}`)
  await Promise.all([loadSpecialBizData(), loadPositions()])
}

async function onSubmitCbondAction() {
  if (!cbondForm.customerId || !cbondForm.shareholderId) {
    ElMessage.warning('请先选择股东账户')
    return
  }
  const res = await submitExchangeCbondAction(cbondForm)
  ElMessage.success(`可转债业务申报成功：${res.bizNo}（${res.status}）`)
  await Promise.all([loadSpecialBizData(), loadPositions()])
}

onMounted(async () => {
  await Promise.all([loadMarketStatus(), loadSecurities(), loadShareholders(), loadSessions(), loadQuotes(), loadPositions(), loadOrders(), loadGatewayStatus(), loadExecutions(), loadRecons(), loadSpecialBizData()])
})
</script>

<template>
  <div class="exchange-page">
    <div class="card head-bar">
      <div>
        <div class="head-title">场内证券主数据与市场交易规则</div>
        <div class="head-sub mono" v-if="marketStatus">
          {{ EXCHANGE_LABELS[marketStatus.exchange] || marketStatus.exchange }} ·
          {{ marketStatus.date }} {{ marketStatus.time }} ·
          <el-tag :type="marketStatus.allowOrder ? 'success' : 'info'" size="small">{{ marketStatus.sessionName }}</el-tag>
          · 报单：{{ marketStatus.allowOrder ? '允许' : '禁止' }} · 撤单：{{ marketStatus.allowCancel ? '允许' : '禁止' }}
        </div>
      </div>
      <div style="display: flex; gap: 8px; align-items: center">
        <el-select v-model="marketExchange" style="width: 110px" @change="loadMarketStatus">
          <el-option label="上交所" value="SSE" />
          <el-option label="深交所" value="SZSE" />
          <el-option label="北交所" value="BSE" />
        </el-select>
        <el-button @click="loadMarketStatus">刷新盘中状态</el-button>
      </div>
    </div>

    <div class="card" style="padding: 12px 16px">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="证券主数据与规则" name="security">
          <div class="toolbar-row">
            <el-select v-model="secQuery.exchange" placeholder="交易所" clearable style="width: 110px" @change="loadSecurities">
              <el-option label="上交所" value="SSE" />
              <el-option label="深交所" value="SZSE" />
              <el-option label="北交所" value="BSE" />
            </el-select>
            <el-select v-model="secQuery.securityType" placeholder="证券类别" clearable style="width: 115px" @change="loadSecurities">
              <el-option v-for="(lbl, k) in SEC_TYPE_LABELS" :key="k" :label="lbl" :value="k" />
            </el-select>
            <el-input v-model="secQuery.keyword" placeholder="代码 / 简称" clearable style="width: 180px" @keyup.enter="loadSecurities" />
            <el-button type="primary" @click="loadSecurities">查询</el-button>
            <el-button v-if="userStore.hasPerm('exchange:security:save')" type="primary" plain style="margin-left: auto" @click="openCreateSec">
              新增证券
            </el-button>
          </div>
          <el-table v-loading="secLoading" :data="secRows" stripe>
            <el-table-column label="交易所" width="76">
              <template #default="{ row }">{{ EXCHANGE_LABELS[row.exchange] || row.exchange }}</template>
            </el-table-column>
            <el-table-column prop="securityCode" label="证券代码" width="90" />
            <el-table-column prop="securityName" label="证券简称" min-width="115" show-overflow-tooltip />
            <el-table-column label="类别/板块" width="115">
              <template #default="{ row }">
                {{ SEC_TYPE_LABELS[row.securityType] || row.securityType }} · {{ BOARD_LABELS[row.board] || row.board }}
              </template>
            </el-table-column>
            <el-table-column label="交收" width="58" align="center">
              <template #default="{ row }">T+{{ row.settlementCycle }}</template>
            </el-table-column>
            <el-table-column label="涨跌幅" width="72" align="right">
              <template #default="{ row }">{{ (Number(row.priceLimitPct) * 100).toFixed(0) }}%</template>
            </el-table-column>
            <el-table-column label="Tick" width="68" align="right">
              <template #default="{ row }">{{ Number(row.tickSize).toFixed(3) }}</template>
            </el-table-column>
            <el-table-column label="买/卖单位" width="88" align="center">
              <template #default="{ row }">{{ row.buyLotSize }} / {{ row.sellLotSize }}</template>
            </el-table-column>
            <el-table-column label="昨收" width="78" align="right">
              <template #default="{ row }"><span class="num">{{ Number(row.prevClose).toFixed(3) }}</span></template>
            </el-table-column>
            <el-table-column label="状态" width="72" align="center">
              <template #default="{ row }">
                <el-tag :type="row.status === 0 ? 'success' : row.status === 1 ? 'warning' : 'info'" size="small">
                  {{ row.status === 0 ? '正常' : row.status === 1 ? '停牌' : '退市' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openCheckDialog(row as ExchangeSecurityRow)">试算</el-button>
                <el-button v-if="userStore.hasPerm('exchange:security:save')" link type="primary" @click="openEditSec(row as ExchangeSecurityRow)">编辑</el-button>
                <el-button
                  v-if="userStore.hasPerm('exchange:security:save') && (row as ExchangeSecurityRow).status !== 2"
                  link
                  :type="(row as ExchangeSecurityRow).status === 0 ? 'warning' : 'success'"
                  @click="onToggleSecStatus(row as ExchangeSecurityRow, (row as ExchangeSecurityRow).status === 0 ? 1 : 0)"
                >
                  {{ (row as ExchangeSecurityRow).status === 0 ? '停牌' : '复牌' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="secQuery.pageNo"
            v-model:page-size="secQuery.pageSize"
            :total="secTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadSecurities"
          />
        </el-tab-pane>

        <el-tab-pane label="股东账户与交易单元" name="shareholder">
          <div class="toolbar-row">
            <el-select v-model="shQuery.exchange" placeholder="交易所" clearable style="width: 110px" @change="loadShareholders">
              <el-option label="上交所" value="SSE" />
              <el-option label="深交所" value="SZSE" />
              <el-option label="北交所" value="BSE" />
            </el-select>
            <el-input v-model="shQuery.keyword" placeholder="股东代码 / 交易单元" clearable style="width: 200px" @keyup.enter="loadShareholders" />
            <el-button type="primary" @click="loadShareholders">查询</el-button>
            <el-button v-if="userStore.hasPerm('exchange:shareholder:save')" type="primary" plain style="margin-left: auto" @click="openCreateSh">
              绑定股东账户
            </el-button>
          </div>
          <el-table v-loading="shLoading" :data="shRows" stripe>
            <el-table-column prop="customerNo" label="客户号" width="110" />
            <el-table-column prop="customerName" label="客户名称" min-width="140" show-overflow-tooltip />
            <el-table-column label="交易所" width="84">
              <template #default="{ row }">{{ EXCHANGE_LABELS[row.exchange] || row.exchange }}</template>
            </el-table-column>
            <el-table-column prop="shareholderNo" label="股东代码" width="130" />
            <el-table-column prop="pbuCode" label="交易单元(PBU)" width="115" />
            <el-table-column label="指定交易" width="90" align="center">
              <template #default="{ row }">
                <el-tag :type="row.designatedStatus === 1 ? 'success' : 'warning'" size="small">
                  {{ row.designatedStatus === 1 ? '已指定' : '未指定' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="76" align="center">
              <template #default="{ row }">
                <el-tag :type="row.status === 0 ? 'success' : 'danger'" size="small">
                  {{ row.status === 0 ? '正常' : row.status === 1 ? '冻结' : '销户' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="备注" min-width="140" show-overflow-tooltip />
            <el-table-column v-if="userStore.hasPerm('exchange:shareholder:save')" label="操作" width="120" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openEditSh(row as ExchangeShareholderRow)">编辑</el-button>
                <el-button link :type="(row as ExchangeShareholderRow).status === 0 ? 'danger' : 'success'" @click="onToggleShStatus(row as ExchangeShareholderRow)">
                  {{ (row as ExchangeShareholderRow).status === 0 ? '冻结' : '解冻' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="shQuery.pageNo"
            v-model:page-size="shQuery.pageSize"
            :total="shTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadShareholders"
          />
        </el-tab-pane>

        <el-tab-pane label="交易所盘中时段" name="session">
          <div class="toolbar-row">
            <el-select v-model="sessExchange" placeholder="全部交易所" clearable style="width: 130px" @change="loadSessions">
              <el-option label="上交所" value="SSE" />
              <el-option label="深交所" value="SZSE" />
              <el-option label="北交所" value="BSE" />
            </el-select>
            <el-button @click="loadSessions">刷新</el-button>
          </div>
          <el-table v-loading="sessLoading" :data="sessRows" stripe>
            <el-table-column label="交易所" width="84">
              <template #default="{ row }">{{ EXCHANGE_LABELS[row.exchange] || row.exchange }}</template>
            </el-table-column>
            <el-table-column prop="sessionCode" label="时段编码" width="185" show-overflow-tooltip />
            <el-table-column prop="sessionName" label="时段名称" width="150" />
            <el-table-column label="起止时间" width="150">
              <template #default="{ row }">{{ row.startTime }} ~ {{ row.endTime }}</template>
            </el-table-column>
            <el-table-column label="允许报单" width="88" align="center">
              <template #default="{ row }">
                <el-tag :type="row.allowOrder === 1 ? 'success' : 'info'" size="small">{{ row.allowOrder === 1 ? '允许' : '禁止' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="允许撤单" width="88" align="center">
              <template #default="{ row }">
                <el-tag :type="row.allowCancel === 1 ? 'success' : 'danger'" size="small">{{ row.allowCancel === 1 ? '允许' : '禁撤' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="规则说明" min-width="160" show-overflow-tooltip />
            <el-table-column v-if="userStore.hasPerm('exchange:session:save')" label="操作" width="80" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openEditSession(row as ExchangeMarketSessionRow)">配置</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="实时行情与盘口" name="quote">
          <div class="toolbar-row">
            <el-select v-model="quoteExchange" placeholder="交易所" clearable style="width: 110px" @change="loadQuotes">
              <el-option label="上交所" value="SSE" />
              <el-option label="深交所" value="SZSE" />
              <el-option label="北交所" value="BSE" />
            </el-select>
            <el-input v-model="quoteKeyword" placeholder="证券代码" clearable style="width: 160px" @keyup.enter="loadQuotes" />
            <el-button type="primary" @click="loadQuotes">查询</el-button>
            <el-button v-if="userStore.hasPerm('exchange:quote:sync')" type="success" plain style="margin-left: auto" @click="onRefreshAllQuotes">
              全市场刷新快照
            </el-button>
          </div>
          <div style="display: grid; grid-template-columns: 1fr 310px; gap: 14px; align-items: start">
            <el-table v-loading="quoteLoading" :data="quoteRows" stripe highlight-current-row @current-change="(r: ExchangeQuoteRow | null) => { if (r) selectedQuote = r }">
              <el-table-column label="交易所" width="76">
                <template #default="{ row }">{{ EXCHANGE_LABELS[row.exchange] || row.exchange }}</template>
              </el-table-column>
              <el-table-column prop="securityCode" label="证券代码" width="88" />
              <el-table-column label="最新价" width="88" align="right">
                <template #default="{ row }"><span class="num">{{ Number(row.lastPrice).toFixed(3) }}</span></template>
              </el-table-column>
              <el-table-column label="昨收" width="84" align="right">
                <template #default="{ row }"><span class="num">{{ Number(row.prevClose).toFixed(3) }}</span></template>
              </el-table-column>
              <el-table-column label="涨停 / 跌停" width="145" align="right">
                <template #default="{ row }">
                  <span class="num">{{ Number(row.upperLimit).toFixed(2) }} / {{ Number(row.lowerLimit).toFixed(2) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="买一 / 卖一" width="145" align="right">
                <template #default="{ row }">
                  <span class="num">{{ Number(row.bid1Price).toFixed(3) }} / {{ Number(row.ask1Price).toFixed(3) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="成交量(股)" width="110" align="right">
                <template #default="{ row }"><span class="num">{{ Number(row.volume).toLocaleString() }}</span></template>
              </el-table-column>
              <el-table-column prop="quoteTime" label="行情时间" min-width="150" show-overflow-tooltip />
            </el-table>

            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)" v-if="selectedQuote">
              <div style="font-weight: 600; margin-bottom: 8px">
                五档盘口 · {{ selectedQuote.exchange }} {{ selectedQuote.securityCode }}
              </div>
              <div class="book-grid">
                <div class="book-row ask"><span>卖五</span><span class="num">{{ Number(selectedQuote.ask5Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.ask5Vol }}</span></div>
                <div class="book-row ask"><span>卖四</span><span class="num">{{ Number(selectedQuote.ask4Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.ask4Vol }}</span></div>
                <div class="book-row ask"><span>卖三</span><span class="num">{{ Number(selectedQuote.ask3Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.ask3Vol }}</span></div>
                <div class="book-row ask"><span>卖二</span><span class="num">{{ Number(selectedQuote.ask2Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.ask2Vol }}</span></div>
                <div class="book-row ask"><span>卖一</span><span class="num">{{ Number(selectedQuote.ask1Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.ask1Vol }}</span></div>
                <div class="book-mid">最新价 {{ Number(selectedQuote.lastPrice).toFixed(3) }}</div>
                <div class="book-row bid"><span>买一</span><span class="num">{{ Number(selectedQuote.bid1Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.bid1Vol }}</span></div>
                <div class="book-row bid"><span>买二</span><span class="num">{{ Number(selectedQuote.bid2Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.bid2Vol }}</span></div>
                <div class="book-row bid"><span>买三</span><span class="num">{{ Number(selectedQuote.bid3Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.bid3Vol }}</span></div>
                <div class="book-row bid"><span>买四</span><span class="num">{{ Number(selectedQuote.bid4Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.bid4Vol }}</span></div>
                <div class="book-row bid"><span>买五</span><span class="num">{{ Number(selectedQuote.bid5Price).toFixed(3) }}</span><span class="num">{{ selectedQuote.bid5Vol }}</span></div>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane label="盘前风控与委托" name="order">
          <div style="display: grid; grid-template-columns: 360px 1fr; gap: 14px; align-items: start; margin-bottom: 14px">
            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)">
              <div style="font-weight: 600; margin-bottom: 10px">盘前风控与委托下单</div>
              <el-form :model="orderForm" label-width="96px" size="small">
                <el-form-item label="股东账户">
                  <el-select v-model="orderForm.shareholderId" placeholder="选择股东账户" style="width: 100%" @change="(val: string) => { const s = shRows.find(i => i.id === val); if (s) { orderForm.customerId = s.customerId; orderForm.exchange = s.exchange } }">
                    <el-option v-for="s in shRows" :key="s.id" :label="`${s.customerName || s.customerId} · ${s.exchange} ${s.shareholderNo}`" :value="s.id" />
                  </el-select>
                </el-form-item>
                <el-form-item label="交易所 / 证券">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-select v-model="orderForm.exchange" style="width: 95px">
                      <el-option label="上交所" value="SSE" />
                      <el-option label="深交所" value="SZSE" />
                      <el-option label="北交所" value="BSE" />
                    </el-select>
                    <el-input v-model="orderForm.securityCode" placeholder="证券代码" style="flex: 1" />
                  </div>
                </el-form-item>
                <el-form-item label="买卖方向">
                  <el-radio-group v-model="orderForm.side">
                    <el-radio-button value="BUY">买入 BUY</el-radio-button>
                    <el-radio-button value="SELL">卖出 SELL</el-radio-button>
                  </el-radio-group>
                </el-form-item>
                <el-form-item label="价格 / 数量">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-input-number v-model="orderForm.price" :precision="3" :step="0.1" :min="0.001" style="flex: 1" />
                    <el-input-number v-model="orderForm.qty" :step="100" :min="1" style="flex: 1" />
                  </div>
                </el-form-item>
                <div style="display: flex; gap: 8px; margin-top: 8px">
                  <el-button @click="onPreCheckOrder">盘前风控预检</el-button>
                  <el-button v-if="userStore.hasPerm('exchange:order:trade')" type="primary" :loading="orderSubmitting" @click="onSubmitOrder">
                    提交委托
                  </el-button>
                </div>
              </el-form>
              <div v-if="preCheckResp" style="margin-top: 10px; padding: 8px; background: var(--el-fill-color-light); border-radius: 6px; font-size: 12px">
                <div>
                  预检结论：
                  <el-tag :type="preCheckResp.passed ? 'success' : 'danger'" size="small">{{ preCheckResp.passed ? '通过' : '拦截' }}</el-tag>
                  · 估算金额：¥{{ preCheckResp.estimatedAmountYuan || '0.00' }}
                </div>
                <div v-if="preCheckResp.cageLower && preCheckResp.cageUpper" style="margin-top: 4px">
                  价格笼子：[{{ preCheckResp.cageLower }}, {{ preCheckResp.cageUpper }}]
                </div>
                <div v-for="(r, idx) in preCheckResp.reasons" :key="idx" style="color: var(--el-color-danger); margin-top: 3px">
                  · {{ r }}
                </div>
              </div>
            </div>

            <div>
              <div style="font-weight: 600; margin-bottom: 8px">场内证券持仓与实时盯市（点击快速填入委托）</div>
              <el-table v-loading="posLoading" :data="posRows" stripe size="small">
                <el-table-column prop="customerName" label="客户" width="96" show-overflow-tooltip />
                <el-table-column label="证券" min-width="115" show-overflow-tooltip>
                  <template #default="{ row }">{{ row.exchange }} {{ row.securityCode }} {{ row.securityName }}</template>
                </el-table-column>
                <el-table-column prop="totalQty" label="总持仓" width="66" align="right" />
                <el-table-column prop="availableQty" label="可卖" width="66" align="right" />
                <el-table-column prop="todayBoughtQty" label="T+1锁定" width="68" align="right" />
                <el-table-column prop="frozenSellQty" label="在途" width="58" align="right" />
                <el-table-column label="市值(元)" width="88" align="right">
                  <template #default="{ row }"><span class="num">{{ row.marketValueYuan }}</span></template>
                </el-table-column>
                <el-table-column label="浮盈(元)" width="84" align="right">
                  <template #default="{ row }"><span class="num">{{ row.unrealizedPnlYuan }}</span></template>
                </el-table-column>
                <el-table-column label="快捷" width="84" fixed="right">
                  <template #default="{ row }">
                    <el-button link type="primary" @click="fillOrderFromPosition(row as ExchangePositionRow, 'BUY')">买</el-button>
                    <el-button link type="warning" @click="fillOrderFromPosition(row as ExchangePositionRow, 'SELL')">卖</el-button>
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </div>

          <div class="toolbar-row">
            <el-select v-model="orderQuery.exchange" placeholder="交易所" clearable style="width: 110px" @change="loadOrders">
              <el-option label="上交所" value="SSE" />
              <el-option label="深交所" value="SZSE" />
              <el-option label="北交所" value="BSE" />
            </el-select>
            <el-select v-model="orderQuery.side" placeholder="方向" clearable style="width: 95px" @change="loadOrders">
              <el-option label="BUY" value="BUY" />
              <el-option label="SELL" value="SELL" />
            </el-select>
            <el-input v-model="orderQuery.keyword" placeholder="委托号 / 证券代码" clearable style="width: 180px" @keyup.enter="loadOrders" />
            <el-button type="primary" @click="loadOrders">查询委托</el-button>
          </div>
          <el-table v-loading="orderLoading" :data="orderRows" stripe>
            <el-table-column prop="orderNo" label="委托单号" width="165" />
            <el-table-column prop="brokerOrderId" label="券商单号" width="115" show-overflow-tooltip />
            <el-table-column label="交易所/代码" width="120">
              <template #default="{ row }">{{ row.exchange }} {{ row.securityCode }}</template>
            </el-table-column>
            <el-table-column prop="securityName" label="证券简称" width="110" show-overflow-tooltip />
            <el-table-column label="方向" width="76" align="center">
              <template #default="{ row }">
                <el-tag :type="row.side === 'BUY' ? 'danger' : 'success'" size="small">{{ row.side }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="委托价" width="84" align="right">
              <template #default="{ row }"><span class="num">{{ Number(row.price).toFixed(3) }}</span></template>
            </el-table-column>
            <el-table-column prop="qty" label="委托量" width="80" align="right" />
            <el-table-column prop="filledQty" label="已成交" width="80" align="right" />
            <el-table-column prop="status" label="状态" width="115" align="center" />
            <el-table-column prop="tradeDate" label="交易日" width="105" />
            <el-table-column label="操作" width="185" fixed="right">
              <template #default="{ row }">
                <el-button v-if="userStore.hasPerm('exchange:execution:manage') && ['NEW', 'PART_FILLED'].includes(row.status)" link type="primary" @click="onSimulateFill(row as ExchangeOrderRow, 0.5)">
                  半成
                </el-button>
                <el-button v-if="userStore.hasPerm('exchange:execution:manage') && ['NEW', 'PART_FILLED'].includes(row.status)" link type="success" @click="onSimulateFill(row as ExchangeOrderRow, 1)">
                  全成
                </el-button>
                <el-button v-if="userStore.hasPerm('exchange:order:trade') && ['PENDING_NEW', 'NEW', 'PART_FILLED'].includes(row.status)" link type="danger" @click="onCancelOrder(row as ExchangeOrderRow)">
                  撤单
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="报盘与成交回报" name="execution">
          <div class="card" style="padding: 12px; margin-bottom: 12px; border: 1px solid var(--el-border-color-lighter); display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px" v-if="gwStatus">
            <div class="mono" style="font-size: 13px">
              报盘通道：<strong>{{ gwStatus.channelCode }}</strong> ·
              状态：<el-tag :type="gwStatus.connected ? 'success' : 'danger'" size="small">{{ gwStatus.state }}</el-tag> ·
              累计报盘：{{ gwStatus.sentCount }} · 重连次数：{{ gwStatus.reconnectCount }}
            </div>
            <div v-if="userStore.hasPerm('exchange:execution:manage')" style="display: flex; gap: 8px">
              <el-button size="small" type="warning" plain @click="onDisconnectGw" :disabled="!gwStatus.connected">模拟断线</el-button>
              <el-button size="small" type="success" @click="onReconnectGw">重连并同步</el-button>
              <el-button size="small" type="primary" plain @click="onSyncOpenOrders">同步未结委托</el-button>
            </div>
          </div>

          <div class="toolbar-row">
            <el-select v-model="execQuery.exchange" placeholder="交易所" clearable style="width: 110px" @change="loadExecutions">
              <el-option label="上交所" value="SSE" />
              <el-option label="深交所" value="SZSE" />
              <el-option label="北交所" value="BSE" />
            </el-select>
            <el-input v-model="execQuery.keyword" placeholder="委托号 / 券商单号 / 成交号 / 证券代码" clearable style="width: 240px" @keyup.enter="loadExecutions" />
            <el-button type="primary" @click="loadExecutions">查询回报</el-button>
          </div>
          <el-table v-loading="execLoading" :data="execRows" stripe>
            <el-table-column prop="execId" label="成交回报编号" width="160" />
            <el-table-column prop="orderNo" label="委托单号" width="165" />
            <el-table-column prop="brokerOrderId" label="券商单号" width="120" />
            <el-table-column prop="execType" label="回报类型" width="96" align="center" />
            <el-table-column label="证券" width="115">
              <template #default="{ row }">{{ row.exchange }} {{ row.securityCode }}</template>
            </el-table-column>
            <el-table-column label="方向" width="76" align="center">
              <template #default="{ row }">
                <el-tag :type="row.side === 'BUY' ? 'danger' : 'success'" size="small">{{ row.side }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="成交价" width="88" align="right">
              <template #default="{ row }"><span class="num">{{ Number(row.execPrice).toFixed(3) }}</span></template>
            </el-table-column>
            <el-table-column prop="execQty" label="成交量" width="85" align="right" />
            <el-table-column label="成交额(元)" width="110" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.execAmountFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="税费(元)" width="90" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.totalFeeFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="净清算(元)" width="110" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.netAmountFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column prop="execTime" label="回报时间" min-width="155" show-overflow-tooltip />
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="成本与交收清算" name="clearing">
          <div style="display: grid; grid-template-columns: 1fr 1fr; gap: 14px; margin-bottom: 14px">
            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)">
              <div style="font-weight: 600; margin-bottom: 8px">税费计算引擎试算（佣金最低5元 + 卖出印花税 + 过户/经手/证管费）</div>
              <div class="toolbar-row" style="margin-bottom: 8px">
                <el-select v-model="feeForm.securityType" style="width: 95px">
                  <el-option label="股票" value="STOCK" />
                  <el-option label="ETF" value="ETF" />
                  <el-option label="可转债" value="CBOND" />
                </el-select>
                <el-select v-model="feeForm.side" style="width: 88px">
                  <el-option label="BUY" value="BUY" />
                  <el-option label="SELL" value="SELL" />
                </el-select>
                <el-input-number v-model="feeForm.price" :precision="3" :min="0.001" style="width: 138px" />
                <el-input-number v-model="feeForm.qty" :step="100" :min="1" style="width: 138px" />
                <el-button type="primary" @click="onCalcFee">试算税费</el-button>
              </div>
              <div v-if="feeResult" class="mono" style="font-size: 12px; line-height: 1.7">
                成交额：¥{{ (Number(feeResult.execAmountFen || 0) / 100).toFixed(2) }} ·
                佣金：¥{{ (Number(feeResult.commissionFen || 0) / 100).toFixed(2) }} ·
                印花税：¥{{ (Number(feeResult.stampDutyFen || 0) / 100).toFixed(2) }} ·
                过户费：¥{{ (Number(feeResult.transferFeeFen || 0) / 100).toFixed(2) }} ·
                经手+证管：¥{{ ((Number(feeResult.handlingFeeFen || 0) + Number(feeResult.secMgmtFeeFen || 0)) / 100).toFixed(2) }} ·
                <strong>总税费：¥{{ (Number(feeResult.totalFeeFen || 0) / 100).toFixed(2) }}</strong> ·
                净清算：¥{{ (Number(feeResult.netAmountFen || 0) / 100).toFixed(2) }}
              </div>
            </div>

            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)">
              <div style="font-weight: 600; margin-bottom: 8px">日终 T+1 持仓释放与中登/券商交收零差异对账</div>
              <div class="toolbar-row" style="margin-bottom: 8px">
                <el-date-picker v-model="eodForm.tradeDate" type="date" value-format="YYYY-MM-DD" style="width: 135px" />
                <el-select v-model="eodForm.exchange" style="width: 95px">
                  <el-option label="上交所" value="SSE" />
                  <el-option label="深交所" value="SZSE" />
                  <el-option label="北交所" value="BSE" />
                </el-select>
                <el-input-number v-model="eodForm.brokerNetCashYuan" :precision="2" placeholder="券商轧差(选填)" style="width: 145px" />
                <el-button v-if="userStore.hasPerm('exchange:clearing:manage')" type="success" @click="onRunEodClearing">
                  执行日终对账
                </el-button>
              </div>
            </div>
          </div>

          <div style="font-weight: 600; margin-bottom: 8px">多口径持仓成本与已实现盈亏</div>
          <el-table :data="posRows" stripe size="small" style="margin-bottom: 14px">
            <el-table-column label="证券" width="140">
              <template #default="{ row }">{{ row.exchange }} {{ row.securityCode }} {{ row.securityName }}</template>
            </el-table-column>
            <el-table-column prop="totalQty" label="总持仓" width="80" align="right" />
            <el-table-column prop="availableQty" label="可卖" width="80" align="right" />
            <el-table-column prop="todayBoughtQty" label="T+1锁定" width="80" align="right" />
            <el-table-column label="成本均价" width="90" align="right">
              <template #default="{ row }"><span class="num">{{ Number(row.avgCost).toFixed(4) }}</span></template>
            </el-table-column>
            <el-table-column prop="costMethod" label="成本法" width="115" align="center" />
            <el-table-column label="累计已实现盈亏" width="120" align="right">
              <template #default="{ row }"><span class="num">{{ row.realizedPnlYuan || '0.00' }}</span></template>
            </el-table-column>
            <el-table-column label="累计税费" width="95" align="right">
              <template #default="{ row }"><span class="num">{{ row.totalFeeYuan || '0.00' }}</span></template>
            </el-table-column>
            <el-table-column label="操作" width="165" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="onViewLots(row as ExchangePositionRow)">FIFO批次</el-button>
                <el-button v-if="userStore.hasPerm('exchange:clearing:manage')" link type="warning" @click="onSwitchCostMethod(row as ExchangePositionRow)">
                  切{{ row.costMethod === 'FIFO' ? '加权' : 'FIFO' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div style="font-weight: 600; margin-bottom: 8px">日终 T+1 担保交收轧差对账记录</div>
          <el-table v-loading="reconLoading" :data="reconRows" stripe size="small">
            <el-table-column prop="tradeDate" label="交易日" width="105" />
            <el-table-column prop="settleDate" label="交收日(T+1)" width="105" />
            <el-table-column prop="exchange" label="交易所" width="76" />
            <el-table-column label="买入总额" width="105" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.buyAmountFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="卖出总额" width="105" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.sellAmountFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="税费总额" width="90" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.totalFeeFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="系统轧差" width="110" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.netCashFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="差异(元)" width="90" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.diffFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="对账状态" width="96" align="center">
              <template #default="{ row }">
                <el-tag :type="row.reconStatus === 'MATCHED' ? 'success' : 'danger'" size="small">{{ row.reconStatus }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="备注" min-width="180" show-overflow-tooltip />
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="公司行动与特色业务" name="corporate">
          <div style="display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 12px; margin-bottom: 14px">
            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)">
              <div style="font-weight: 600; margin-bottom: 8px">公司行动（XD/XR 派息/送转/配股）</div>
              <el-form :model="caForm" label-width="82px" size="small">
                <el-form-item label="交易所/代码">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-select v-model="caForm.exchange" style="width: 85px">
                      <el-option label="上交所" value="SSE" />
                      <el-option label="深交所" value="SZSE" />
                    </el-select>
                    <el-input v-model="caForm.securityCode" style="flex: 1" />
                  </div>
                </el-form-item>
                <el-form-item label="类型/税档">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-select v-model="caForm.actionType" style="flex: 1">
                      <el-option label="派息" value="DIVIDEND" />
                      <el-option label="送股转增" value="BONUS_SHARE" />
                      <el-option label="配股缴款" value="RIGHTS_ISSUE" />
                    </el-select>
                    <el-select v-model="caForm.holdingDaysBucket" style="flex: 1">
                      <el-option label="<1月(20%)" value="LT_1M" />
                      <el-option label="1月-1年(10%)" value="1M_1Y" />
                      <el-option label=">1年(免税)" value="GT_1Y" />
                    </el-select>
                  </div>
                </el-form-item>
                <el-form-item label="10股派/送">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-input-number v-model="caForm.cashDivPer10" :precision="2" :min="0" style="flex: 1" />
                    <el-input-number v-model="caForm.bonusRatioPer10" :precision="2" :min="0" style="flex: 1" />
                  </div>
                </el-form-item>
                <el-button v-if="userStore.hasPerm('exchange:corporate:manage')" type="primary" size="small" @click="onSaveCorporateAction">
                  发布公司行动
                </el-button>
              </el-form>
            </div>

            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)">
              <div style="font-weight: 600; margin-bottom: 8px">ETF 一级市场实物申赎（PCF 现金替代）</div>
              <el-form :model="etfForm" label-width="82px" size="small">
                <el-form-item label="股东账户">
                  <el-select v-model="etfForm.shareholderId" placeholder="选择股东账户" style="width: 100%" @change="(val: string) => { const s = shRows.find(i => i.id === val); if (s) { etfForm.customerId = s.customerId; etfForm.exchange = s.exchange } }">
                    <el-option v-for="s in shRows" :key="s.id" :label="`${s.customerName || s.customerId} · ${s.shareholderNo}`" :value="s.id" />
                  </el-select>
                </el-form-item>
                <el-form-item label="ETF / 方向">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-input v-model="etfForm.etfCode" style="flex: 1" />
                    <el-select v-model="etfForm.bizCategory" style="flex: 1">
                      <el-option label="实物申购" value="ETF_CREATE" />
                      <el-option label="实物赎回" value="ETF_REDEEM" />
                    </el-select>
                  </div>
                </el-form-item>
                <el-form-item label="篮子/替代">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-input-number v-model="etfForm.basketCount" :min="1" style="flex: 1" />
                    <el-input-number v-model="etfForm.cashSubAmountYuan" :precision="2" style="flex: 1" />
                  </div>
                </el-form-item>
                <div style="display: flex; gap: 6px">
                  <el-button v-if="userStore.hasPerm('exchange:corporate:manage')" size="small" @click="onPublishSamplePcf">发布PCF</el-button>
                  <el-button v-if="userStore.hasPerm('exchange:corporate:manage')" type="primary" size="small" @click="onSubmitEtfOrder">提交申赎</el-button>
                </div>
              </el-form>
            </div>

            <div class="card" style="padding: 12px; border: 1px solid var(--el-border-color-lighter)">
              <div style="font-weight: 600; margin-bottom: 8px">可转债（转股/回售/强赎提醒/兑付）</div>
              <el-form :model="cbondForm" label-width="82px" size="small">
                <el-form-item label="股东账户">
                  <el-select v-model="cbondForm.shareholderId" placeholder="选择股东账户" style="width: 100%" @change="(val: string) => { const s = shRows.find(i => i.id === val); if (s) { cbondForm.customerId = s.customerId; cbondForm.exchange = s.exchange } }">
                    <el-option v-for="s in shRows" :key="s.id" :label="`${s.customerName || s.customerId} · ${s.shareholderNo}`" :value="s.id" />
                  </el-select>
                </el-form-item>
                <el-form-item label="转债 / 业务">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-input v-model="cbondForm.cbondCode" style="flex: 1" />
                    <el-select v-model="cbondForm.bizCategory" style="flex: 1">
                      <el-option label="转股申报" value="CBOND_CONVERT" />
                      <el-option label="回售申报" value="CBOND_PUTBACK" />
                      <el-option label="强赎提醒" value="CBOND_REDEEM_ALERT" />
                      <el-option label="到期兑付" value="CBOND_MATURITY" />
                    </el-select>
                  </div>
                </el-form-item>
                <el-form-item label="张数 / 价格">
                  <div style="display: flex; gap: 6px; width: 100%">
                    <el-input-number v-model="cbondForm.applyQty" :min="1" style="flex: 1" />
                    <el-input-number v-model="cbondForm.actionPrice" :precision="2" :min="0.01" style="flex: 1" />
                  </div>
                </el-form-item>
                <el-button v-if="userStore.hasPerm('exchange:corporate:manage')" type="primary" size="small" @click="onSubmitCbondAction">
                  提交转债申报
                </el-button>
              </el-form>
            </div>
          </div>

          <div style="font-weight: 600; margin-bottom: 6px">公司行动列表（XD/XR 除权除息与红利个税）</div>
          <el-table :data="caRows" stripe size="small" style="margin-bottom: 14px">
            <el-table-column prop="actionNo" label="行动编号" width="145" />
            <el-table-column label="证券" width="120">
              <template #default="{ row }">{{ row.exchange }} {{ row.securityCode }}</template>
            </el-table-column>
            <el-table-column prop="actionType" label="类型" width="105" />
            <el-table-column prop="exDate" label="除权除息日" width="105" />
            <el-table-column prop="holdingDaysBucket" label="个税档位" width="90" />
            <el-table-column label="派现总额(元)" width="105" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.totalCashFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column label="红利税(元)" width="95" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.totalTaxFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column prop="totalSharesAdded" label="新增股数" width="90" align="right" />
            <el-table-column prop="status" label="状态" width="90" align="center" />
            <el-table-column label="操作" width="95" fixed="right">
              <template #default="{ row }">
                <el-button v-if="userStore.hasPerm('exchange:corporate:manage') && row.status === 'DRAFT'" link type="success" @click="onExecuteCorporateAction(row as ExchangeCorporateActionRow)">
                  执行除权
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div style="font-weight: 600; margin-bottom: 6px">ETF 一级市场申赎与可转债业务申报流水</div>
          <el-table :data="specialRows" stripe size="small">
            <el-table-column prop="bizNo" label="申报编号" width="145" />
            <el-table-column prop="bizCategory" label="业务类别" width="140" />
            <el-table-column label="标的" width="120">
              <template #default="{ row }">{{ row.exchange }} {{ row.securityCode }}</template>
            </el-table-column>
            <el-table-column prop="applyQty" label="申报数量" width="85" align="right" />
            <el-table-column prop="targetCode" label="目标代码" width="90" />
            <el-table-column prop="targetQty" label="折算股数/份额" width="110" align="right" />
            <el-table-column label="现金差额/兑付(元)" width="125" align="right">
              <template #default="{ row }"><span class="num">{{ (Number(row.cashDiffFen || 0) / 100).toFixed(2) }}</span></template>
            </el-table-column>
            <el-table-column prop="status" label="状态" width="95" align="center" />
            <el-table-column prop="bizDate" label="业务日期" min-width="105" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 证券保存弹窗 -->
    <el-dialog v-model="secDialogVisible" title="场内证券主数据与规则" width="580px">
      <el-form :model="secForm" label-width="115px">
        <el-form-item label="交易所">
          <el-select v-model="secForm.exchange" style="width: 100%">
            <el-option label="上交所 SSE" value="SSE" />
            <el-option label="深交所 SZSE" value="SZSE" />
            <el-option label="北交所 BSE" value="BSE" />
          </el-select>
        </el-form-item>
        <el-form-item label="证券代码"><el-input v-model="secForm.securityCode" /></el-form-item>
        <el-form-item label="证券简称"><el-input v-model="secForm.securityName" /></el-form-item>
        <el-form-item label="类别 / 板块">
          <div style="display: flex; gap: 8px; width: 100%">
            <el-select v-model="secForm.securityType" style="flex: 1">
              <el-option v-for="(lbl, k) in SEC_TYPE_LABELS" :key="k" :label="lbl" :value="k" />
            </el-select>
            <el-select v-model="secForm.board" style="flex: 1">
              <el-option v-for="(lbl, k) in BOARD_LABELS" :key="k" :label="lbl" :value="k" />
            </el-select>
          </div>
        </el-form-item>
        <el-form-item label="交收制度">
          <el-radio-group v-model="secForm.settlementCycle">
            <el-radio :value="1">T+1</el-radio>
            <el-radio :value="0">T+0</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="涨跌幅 / Tick">
          <div style="display: flex; gap: 8px">
            <el-input-number v-model="secForm.priceLimitPct" :precision="4" :step="0.05" :min="0" :max="1" />
            <el-input-number v-model="secForm.tickSize" :precision="4" :step="0.001" :min="0.001" />
          </div>
        </el-form-item>
        <el-form-item label="买/卖最小单位">
          <div style="display: flex; gap: 8px">
            <el-input-number v-model="secForm.buyLotSize" :min="1" />
            <el-input-number v-model="secForm.sellLotSize" :min="1" />
          </div>
        </el-form-item>
        <el-form-item label="昨收盘参考价"><el-input-number v-model="secForm.prevClose" :precision="4" :min="0.001" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="secForm.remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="secDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="secSaving" @click="onSaveSec">保存</el-button>
      </template>
    </el-dialog>

    <!-- 申报规则试算弹窗 -->
    <el-dialog v-model="checkDialogVisible" :title="`申报规则试算 · ${checkSec?.securityCode || ''} ${checkSec?.securityName || ''}`" width="460px">
      <el-form label-width="95px">
        <el-form-item label="方向">
          <el-radio-group v-model="checkForm.side">
            <el-radio value="BUY">买入</el-radio>
            <el-radio value="SELL">卖出</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="申报价格"><el-input-number v-model="checkForm.price" :precision="4" :step="0.01" :min="0.001" /></el-form-item>
        <el-form-item label="申报数量"><el-input-number v-model="checkForm.quantity" :min="1" :step="100" /></el-form-item>
      </el-form>
      <el-alert
        v-if="checkResult"
        :type="checkResult.pass ? 'success' : 'error'"
        :title="checkResult.reason"
        :description="`涨停价：${checkResult.upperLimitPrice ?? '不设限'} · 跌停价：${checkResult.lowerLimitPrice ?? '不设限'} · 预估金额：¥${checkResult.estimatedAmountYuan}`"
        show-icon
        :closable="false"
      />
      <template #footer>
        <el-button @click="checkDialogVisible = false">关闭</el-button>
        <el-button type="primary" @click="onRunRuleCheck">校验规则</el-button>
      </template>
    </el-dialog>

    <!-- 股东账户保存弹窗 -->
    <el-dialog v-model="shDialogVisible" title="股东账户与交易单元" width="480px">
      <el-form :model="shForm" label-width="100px">
        <el-form-item label="客户">
          <el-select v-model="shForm.customerId" filterable style="width: 100%" :disabled="!!shForm.id">
            <el-option v-for="c in customers" :key="c.id" :label="`${c.name}（${c.customerNo}）`" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="交易所">
          <el-select v-model="shForm.exchange" style="width: 100%">
            <el-option label="上交所 SSE" value="SSE" />
            <el-option label="深交所 SZSE" value="SZSE" />
            <el-option label="北交所 BSE" value="BSE" />
          </el-select>
        </el-form-item>
        <el-form-item label="股东代码"><el-input v-model="shForm.shareholderNo" /></el-form-item>
        <el-form-item label="交易单元(PBU)"><el-input v-model="shForm.pbuCode" /></el-form-item>
        <el-form-item label="指定交易">
          <el-switch v-model="shForm.designatedStatus" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="shForm.remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="shDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="onSaveSh">保存</el-button>
      </template>
    </el-dialog>

    <!-- 盘中时段配置弹窗 -->
    <el-dialog v-model="sessDialogVisible" title="编辑交易所盘中时段" width="460px">
      <el-form :model="sessForm" label-width="95px">
        <el-form-item label="时段名称"><el-input v-model="sessForm.sessionName" /></el-form-item>
        <el-form-item label="开始时间"><el-input v-model="sessForm.startTime" placeholder="HH:mm:ss" /></el-form-item>
        <el-form-item label="结束时间"><el-input v-model="sessForm.endTime" placeholder="HH:mm:ss" /></el-form-item>
        <el-form-item label="允许报单"><el-switch v-model="sessForm.allowOrder" :active-value="1" :inactive-value="0" /></el-form-item>
        <el-form-item label="允许撤单"><el-switch v-model="sessForm.allowCancel" :active-value="1" :inactive-value="0" /></el-form-item>
        <el-form-item label="启用"><el-switch v-model="sessForm.enabled" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sessDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="onSaveSession">保存</el-button>
      </template>
    </el-dialog>

    <!-- FIFO 成本批次弹窗 -->
    <el-dialog v-model="lotsDialogVisible" title="持仓 FIFO 成本批次明细" width="640px">
      <el-table :data="lotRows" stripe size="small">
        <el-table-column prop="buyDate" label="买入日期" width="105" />
        <el-table-column prop="orderNo" label="委托单号" width="155" />
        <el-table-column prop="origQty" label="原始数量" width="90" align="right" />
        <el-table-column prop="remainQty" label="剩余未核销" width="95" align="right" />
        <el-table-column label="批次成本价" width="95" align="right">
          <template #default="{ row }"><span class="num">{{ Number(row.costPrice).toFixed(4) }}</span></template>
        </el-table-column>
        <el-table-column label="归集税费(元)" min-width="95" align="right">
          <template #default="{ row }"><span class="num">{{ (Number(row.feeFen || 0) / 100).toFixed(2) }}</span></template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<style scoped>
.exchange-page { display: flex; flex-direction: column; gap: 14px; }
.head-bar { display: flex; justify-content: space-between; align-items: center; padding: 14px 18px; }
.head-title { font-size: 16px; font-weight: 700; color: var(--text-1); }
.head-sub { font-size: 12px; color: var(--text-2); margin-top: 4px; display: flex; align-items: center; gap: 6px; }
.toolbar-row { display: flex; gap: 8px; margin-bottom: 12px; flex-wrap: wrap; align-items: center; }
.book-grid { display: flex; flex-direction: column; gap: 4px; font-size: 12px; }
.book-row { display: grid; grid-template-columns: 44px 1fr 1fr; align-items: center; padding: 3px 6px; border-radius: 4px; }
.book-row .num { text-align: right; }
.book-row.ask { background: rgba(64, 158, 255, 0.06); color: #2b6cb0; }
.book-row.bid { background: rgba(245, 108, 108, 0.06); color: #c53030; }
.book-mid { text-align: center; font-weight: 700; padding: 5px 0; border-top: 1px dashed var(--el-border-color); border-bottom: 1px dashed var(--el-border-color); margin: 2px 0; }
</style>
