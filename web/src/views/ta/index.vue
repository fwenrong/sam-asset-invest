<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { localToday } from '@/utils/date'
import {
  accrueMoneyFundUnpaidYield,
  batchConfirm,
  carryForwardMoneyFundMonthly,
  checkHugeRedeem,
  dailyCheck,
  dispatchOfdApply,
  exportAccountOfd,
  exportApplyOfd,
  exportConfirmOfd,
  exportDividendOfd,
  exportDividendParamOfd,
  exportNavParamOfd,
  getConfirmPage,
  getEodLogs,
  getFeeAccrualPage,
  getHugeRedeemPage,
  getLedgerPage,
  getMoneyFundAccruals,
  getOfdLogs,
  getOfdSftpStatus,
  getTodaySummary,
  importAccountConfirmOfd,
  importConfirmOfd,
  importDividendParamOfd,
  importNavParamOfd,
  manualAdjustLedger,
  processHugeRedeem,
  pullOfdSftp,
  pushOfdSftp,
  reconcileHoldingOfd,
  reverseConfirm,
  runEodStep,
  runFeeAccrual,
  runFullEod,
  settleMoneyFundYield,
  settleProductFees,
  type EodBatchLogRow,
  type FeeAccrualRow,
  type HugeRedeemCheckResp,
  type HugeRedeemDecisionRow,
  type LedgerEntry,
  type MoneyFundAccrualRow,
  type OfdExchangeLogRow,
  type TaConfirm,
} from '@/api/ta'
import { getProductPage, type ProductRow } from '@/api/product'
import { getCustomerPage, type CustomerRow } from '@/api/customer'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()
const route = useRoute()
const router = useRouter()

const TAB_QUERY_MAP: Record<string, 'confirm' | 'ledger' | 'huge' | 'accrual' | 'feeAccrual' | 'eod' | 'ofd'> = {
  confirm: 'confirm',
  ledger: 'ledger',
  huge: 'huge',
  accrual: 'accrual',
  feeAccrual: 'feeAccrual',
  eod: 'eod',
  ofd: 'ofd',
}

function applyRouteTab() {
  const t = String(route.query.tab || '')
  if (t && TAB_QUERY_MAP[t]) {
    activePane.value = TAB_QUERY_MAP[t]
  }
}

watch(() => route.query.tab, applyRouteTab)

const activePane = ref<'confirm' | 'ledger' | 'huge' | 'accrual' | 'feeAccrual' | 'eod' | 'ofd'>(
  TAB_QUERY_MAP[String(route.query.tab || '')] ?? 'confirm',
)
watch(activePane, (val) => {
  if (route.query.tab !== val) {
    router.replace({ query: { ...route.query, tab: val } })
  }
})
const LEDGER_BIZ = ['申购', '赎回', '红利再投', '初始登记', '基金转出', '基金转入', '货币收益结转', 'T+0快赎', '冲正调账', '基金清盘']
const CONFIRM_BIZ = ['申购确认', '赎回确认', '红利再投确认', '—', '基金转出确认', '基金转入确认', '货币收益结转', 'T+0快赎确认', '红冲调账', '基金清盘确认']
const CONFIRM_STATUS_LABEL: Record<number, string> = { 0: '有效', 1: '已冲正', 2: '红冲单' }

const loading = ref(false)
const confirms = ref<TaConfirm[]>([])
const entries = ref<LedgerEntry[]>([])
const confirmTotal = ref(0)
const ledgerTotal = ref(0)
const summary = ref({ count: 0, shares: '0', amount: '0', fee: '0' })

const confirmQuery = reactive({ pageNo: 1, pageSize: 10 })
const ledgerQuery = reactive({ pageNo: 1, pageSize: 10, bizType: undefined as number | undefined })

async function load() {
  loading.value = true
  try {
    const [c, s] = await Promise.all([
      getConfirmPage({ pageNo: confirmQuery.pageNo, pageSize: confirmQuery.pageSize }),
      getTodaySummary(),
    ])
    confirms.value = c.list
    confirmTotal.value = Number(c.total)
    summary.value = s
    const l = await getLedgerPage({
      pageNo: ledgerQuery.pageNo,
      pageSize: ledgerQuery.pageSize,
      bizType: ledgerQuery.bizType,
    })
    entries.value = l.list
    ledgerTotal.value = Number(l.total)
  } finally {
    loading.value = false
  }
}

function fmt(v?: string | number, digits = 2): string {
  if (v === undefined || v === null) return '—'
  return Number(v).toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

/** 金额展示：后端存分，统一转元（千分位 + 2 位小数）；份额/净值用 fmt */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

/** 批量确认（T+1） */
const batchRunning = ref(false)
async function onBatchConfirm() {
  await ElMessageBox.confirm(
    '将扫描全部「已缴款」申购订单与「待确认」赎回订单，按最新净值完成份额确认与登记。确认执行？',
    'T+1 批量确认',
    { type: 'warning' },
  )
  batchRunning.value = true
  try {
    const result = await batchConfirm()
    ElMessage.success(
      `批量确认完成：申购 ${result.confirmedPurchase} 笔、赎回 ${result.confirmedRedeem} 笔、基金转换 ${result.confirmedSwitch || 0} 笔、失败 ${result.failed} 笔`,
    )
    await load()
  } finally {
    batchRunning.value = false
  }
}

/** 日终核对 */
async function onDailyCheck() {
  const diffs = await dailyCheck()
  if (diffs.length === 0) {
    ElMessage.success('日终核对通过：份额台账重算与持仓表完全一致')
  } else {
    ElMessage.error(`日终核对发现 ${diffs.length} 处差异，请检查台账分录`)
    console.warn('dailyCheck diffs:', diffs)
  }
}

/* ---------- 巨额赎回检测与处置 ---------- */
const products = ref<ProductRow[]>([])
const customers = ref<CustomerRow[]>([])
const hugeDecisions = ref<HugeRedeemDecisionRow[]>([])
const hugeTotal = ref(0)
const hugeQuery = reactive({ pageNo: 1, pageSize: 10, productId: '' })
const hugeDialogVisible = ref(false)
const hugeForm = reactive({ productId: '', tradeDate: localToday(), policy: 'PRORATA' })
const hugeCheckResult = ref<HugeRedeemCheckResp | null>(null)
const hugeWorking = ref(false)

async function ensureProductsLoaded() {
  if (products.value.length === 0) {
    const res = await getProductPage({ pageNo: 1, pageSize: 200 })
    products.value = res.list
  }
}

async function ensureCustomersLoaded() {
  if (customers.value.length === 0) {
    const res = await getCustomerPage({ pageNo: 1, pageSize: 200 })
    customers.value = res.list
  }
}

async function loadHugeDecisions() {
  const res = await getHugeRedeemPage({
    productId: hugeQuery.productId || undefined,
    pageNo: hugeQuery.pageNo,
    pageSize: hugeQuery.pageSize,
  })
  hugeDecisions.value = res.list
  hugeTotal.value = Number(res.total)
}

async function openHugeDialog() {
  await ensureProductsLoaded()
  hugeCheckResult.value = null
  if (!hugeForm.productId && products.value.length > 0) {
    hugeForm.productId = products.value[0].id
  }
  hugeDialogVisible.value = true
}

async function onCheckHuge() {
  if (!hugeForm.productId) {
    ElMessage.warning('请选择基金产品')
    return
  }
  hugeWorking.value = true
  try {
    hugeCheckResult.value = await checkHugeRedeem(hugeForm.productId, hugeForm.tradeDate || undefined)
    if (hugeCheckResult.value.policy) hugeForm.policy = hugeCheckResult.value.policy
  } finally {
    hugeWorking.value = false
  }
}

async function onProcessHuge() {
  if (!hugeForm.productId) return
  hugeWorking.value = true
  try {
    await processHugeRedeem(hugeForm.productId, hugeForm.tradeDate || undefined, hugeForm.policy)
    ElMessage.success('巨额赎回处置已执行')
    hugeDialogVisible.value = false
    activePane.value = 'huge'
    await loadHugeDecisions()
    await load()
  } finally {
    hugeWorking.value = false
  }
}

/* ---------- 货币基金收益结转 ---------- */
const moneyFunds = computed(() => products.value.filter((p) => p.type === 3))
const accruals = ref<MoneyFundAccrualRow[]>([])
const accrualTotal = ref(0)
const accrualQuery = reactive({ pageNo: 1, pageSize: 10, productId: '' })
const yieldDialogVisible = ref(false)
const yieldForm = reactive({
  productId: '',
  yieldDate: localToday(),
  profit10k: 0.65,
  annualized7d: 2.38,
})
const yieldWorking = ref(false)

async function loadAccruals() {
  const res = await getMoneyFundAccruals({
    productId: accrualQuery.productId || undefined,
    pageNo: accrualQuery.pageNo,
    pageSize: accrualQuery.pageSize,
  })
  accruals.value = res.list
  accrualTotal.value = Number(res.total)
}

async function openYieldDialog() {
  await ensureProductsLoaded()
  if (!yieldForm.productId && moneyFunds.value.length > 0) {
    yieldForm.productId = moneyFunds.value[0].id
  }
  yieldDialogVisible.value = true
}

async function onAccrueUnpaidYield() {
  if (!yieldForm.productId || !yieldForm.profit10k) {
    ElMessage.warning('请选择货币基金并填写万份收益')
    return
  }
  yieldWorking.value = true
  try {
    const r = await accrueMoneyFundUnpaidYield(
      yieldForm.productId,
      yieldForm.profit10k,
      yieldForm.yieldDate || undefined,
      yieldForm.annualized7d || undefined,
    )
    ElMessage.success(`未付收益计提完成：计提 ${r.accruedCount} 户，合计待结转 ${r.totalUnpaidGainShares} 份`)
    yieldDialogVisible.value = false
    activePane.value = 'accrual'
    await loadAccruals()
  } finally {
    yieldWorking.value = false
  }
}

async function onCarryMonthlyYield() {
  await ensureProductsLoaded()
  const pid = yieldForm.productId || moneyFunds.value[0]?.id
  if (!pid) {
    ElMessage.warning('暂无货币基金产品')
    return
  }
  yieldWorking.value = true
  try {
    const r = await carryForwardMoneyFundMonthly(pid, yieldForm.yieldDate || undefined)
    ElMessage.success(`月度未付收益结转完成：结转 ${r.carriedCount} 户，合计 ${r.totalCarriedShares} 份`)
    activePane.value = 'accrual'
    await loadAccruals()
    await load()
  } finally {
    yieldWorking.value = false
  }
}

async function onSettleYield() {
  if (!yieldForm.productId || !yieldForm.profit10k) {
    ElMessage.warning('请选择货币基金并填写万份收益')
    return
  }
  yieldWorking.value = true
  try {
    const r = await settleMoneyFundYield(
      yieldForm.productId,
      yieldForm.profit10k,
      yieldForm.yieldDate || undefined,
      yieldForm.annualized7d || undefined,
    )
    ElMessage.success(`结转完成：成功 ${r.settledCount} 户，跳过 ${r.skippedCount} 户，合计增发 ${r.totalGainShares} 份`)
    yieldDialogVisible.value = false
    activePane.value = 'accrual'
    await loadAccruals()
    await load()
  } finally {
    yieldWorking.value = false
  }
}

/* ---------- 确认红冲与人工调账 ---------- */
const reverseDialogVisible = ref(false)
const reverseWorking = ref(false)
const reverseTarget = ref<TaConfirm | null>(null)
const reverseForm = reactive({ reason: '', refundCash: true })

function openReverseDialog(row: TaConfirm) {
  reverseTarget.value = row
  reverseForm.reason = ''
  reverseForm.refundCash = true
  reverseDialogVisible.value = true
}

async function onReverseSubmit() {
  if (!reverseTarget.value || !reverseForm.reason.trim()) {
    ElMessage.warning('请填写红冲原因')
    return
  }
  reverseWorking.value = true
  try {
    const res = await reverseConfirm(reverseTarget.value.id, reverseForm.reason.trim(), reverseForm.refundCash)
    ElMessage.success(`红冲完成，生成红冲单 ${res.confirmNo}`)
    reverseDialogVisible.value = false
    await load()
  } finally {
    reverseWorking.value = false
  }
}

const adjustDialogVisible = ref(false)
const adjustWorking = ref(false)
const adjustForm = reactive({
  customerId: '',
  productId: '',
  deltaShares: 0,
  deltaAmountYuan: 0,
  nav: 1,
  reason: '',
})

async function openAdjustDialog() {
  await Promise.all([ensureCustomersLoaded(), ensureProductsLoaded()])
  adjustForm.deltaShares = 0
  adjustForm.deltaAmountYuan = 0
  adjustForm.nav = 1
  adjustForm.reason = ''
  adjustDialogVisible.value = true
}

async function onAdjustSubmit() {
  if (!adjustForm.customerId || !adjustForm.productId || !adjustForm.deltaShares || !adjustForm.reason.trim()) {
    ElMessage.warning('请填写客户、产品、调账份额及原因')
    return
  }
  adjustWorking.value = true
  try {
    const res = await manualAdjustLedger({
      customerId: adjustForm.customerId,
      productId: adjustForm.productId,
      deltaShares: adjustForm.deltaShares,
      deltaAmountFen: adjustForm.deltaAmountYuan ? yuanToFen(adjustForm.deltaAmountYuan) : 0,
      nav: adjustForm.nav || undefined,
      reason: adjustForm.reason.trim(),
    })
    ElMessage.success(`调账登记成功（${res.confirmNo}）`)
    adjustDialogVisible.value = false
    await load()
  } finally {
    adjustWorking.value = false
  }
}

/* ---------- 产品管理费/托管费日计提 ---------- */
const feeAccruals = ref<FeeAccrualRow[]>([])
const feeAccrualTotal = ref(0)
const feeAccrualQuery = reactive({ pageNo: 1, pageSize: 10, accrualDate: '' })
const feeSettleForm = reactive({ periodType: 'MONTH' as 'MONTH' | 'QUARTER', periodValue: '' })
const feeAccrualRunning = ref(false)

async function loadFeeAccruals() {
  const res = await getFeeAccrualPage({
    accrualDate: feeAccrualQuery.accrualDate || undefined,
    pageNo: feeAccrualQuery.pageNo,
    pageSize: feeAccrualQuery.pageSize,
  })
  feeAccruals.value = res.list
  feeAccrualTotal.value = Number(res.total)
}

async function onRunFeeAccrual() {
  feeAccrualRunning.value = true
  try {
    const r = await runFeeAccrual(feeAccrualQuery.accrualDate || undefined)
    ElMessage.success(`计提完成（${r.accrualDate}）：新计提 ${r.accruedCount} 只，跳过 ${r.skippedCount} 只，合计 ¥${fmtMoney(r.totalFeeFen)}`)
    activePane.value = 'feeAccrual'
    await loadFeeAccruals()
  } finally {
    feeAccrualRunning.value = false
  }
}

async function onSettleProductFees() {
  feeAccrualRunning.value = true
  try {
    const r = await settleProductFees({
      periodType: feeSettleForm.periodType,
      periodValue: feeSettleForm.periodValue || undefined,
    })
    ElMessage.success(`汇总划款完成(${r.startDate}~${r.endDate})：生成清算单 ${r.billCount} 笔，绑定计提 ${r.accrualRowsBound} 条，合计 ¥${fmtMoney(r.totalAmountFen)}`)
    activePane.value = 'feeAccrual'
    await loadFeeAccruals()
  } finally {
    feeAccrualRunning.value = false
  }
}

/* ---------- 日终批处理定时调度链路 ---------- */
const eodLogs = ref<EodBatchLogRow[]>([])
const eodTotal = ref(0)
const eodQuery = reactive({ pageNo: 1, pageSize: 10, bizDate: '', stepCode: '' })
const eodRunning = ref(false)
const EOD_STEP_LABELS: Record<string, string> = {
  FULL_EOD: '全链路日终',
  NAV_SYNC: '净值入库',
  AUTO_CANCEL_UNPAID: '超时撤单解冻',
  AUTO_CONFIRM: '自动定投+TA确认',
  MONEY_FUND_YIELD: '货基收益结转',
  FEE_ACCRUAL: '产品费用计提',
  AUTO_RECONCILE: '自动核对+银企对账',
  HOLDING_SNAPSHOT: '每日持仓快照',
}

async function loadEodLogs() {
  const res = await getEodLogs({
    bizDate: eodQuery.bizDate || undefined,
    stepCode: eodQuery.stepCode || undefined,
    pageNo: eodQuery.pageNo,
    pageSize: eodQuery.pageSize,
  })
  eodLogs.value = res.list
  eodTotal.value = Number(res.total)
}

async function onRunFullEod() {
  await ElMessageBox.confirm('将顺序执行：净值入库 → 超时撤单解冻 → 定投/TA确认 → 费用计提 → 自动对账核对。确认触发？', '执行日终批处理全链路', { type: 'warning' })
  eodRunning.value = true
  try {
    const res = await runFullEod(eodQuery.bizDate || undefined)
    ElMessage.success(`日终批处理完成：${res.overall.summary}`)
    activePane.value = 'eod'
    await loadEodLogs()
    await load()
  } finally {
    eodRunning.value = false
  }
}

async function onRunEodStep(stepCode: string) {
  eodRunning.value = true
  try {
    const row = await runEodStep(stepCode, eodQuery.bizDate || undefined)
    ElMessage.success(`${EOD_STEP_LABELS[stepCode] || stepCode}完成：${row.summary}`)
    activePane.value = 'eod'
    await loadEodLogs()
    await load()
  } finally {
    eodRunning.value = false
  }
}

/* ---------- 中登 OFD 报盘 ---------- */
const ofdLogs = ref<OfdExchangeLogRow[]>([])
const ofdTotal = ref(0)
const ofdQuery = reactive({ pageNo: 1, pageSize: 10, fileType: '', direction: '' })
const ofdDialogVisible = ref(false)
const ofdWorking = ref(false)
const ofdForm = reactive({
  fileName: 'OFDCFDAT_IMPORT.TXT',
  format: 'FIXED_GBK' as 'FIXED_GBK' | 'PIPE',
  accountAction: 'OPEN' as 'OPEN' | 'CLOSE' | 'MODIFY',
  content: '',
})
const ofdSftpStatus = ref<Record<string, any> | null>(null)

async function loadOfdLogs() {
  const res = await getOfdLogs({
    fileType: ofdQuery.fileType || undefined,
    direction: ofdQuery.direction || undefined,
    pageNo: ofdQuery.pageNo,
    pageSize: ofdQuery.pageSize,
  })
  ofdLogs.value = res.list
  ofdTotal.value = Number(res.total)
}

async function loadOfdSftpStatus() {
  try {
    ofdSftpStatus.value = await getOfdSftpStatus()
  } catch {
    ofdSftpStatus.value = null
  }
}

async function onExportApplyOfd() {
  ofdWorking.value = true
  try {
    const res = await exportApplyOfd(undefined, ofdForm.format)
    ofdForm.fileName = res.fileName
    ofdForm.content = res.content
    ofdDialogVisible.value = true
    ElMessage.success(`已导出 01 申请报盘(${res.formatType || ofdForm.format}) ${res.recordCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onExportConfirmOfd() {
  ofdWorking.value = true
  try {
    const res = await exportConfirmOfd(undefined, ofdForm.format)
    ofdForm.fileName = res.fileName
    ofdForm.content = res.content
    ofdDialogVisible.value = true
    ElMessage.success(`已导出 02 确认报盘(${res.formatType || ofdForm.format}) ${res.recordCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onImportConfirmOfd() {
  if (!ofdForm.content.trim()) {
    ElMessage.warning('请粘贴 02 确认报盘文件内容')
    return
  }
  ofdWorking.value = true
  try {
    const res = await importConfirmOfd({ fileName: ofdForm.fileName || undefined, content: ofdForm.content })
    ElMessage.success(`导入完成(${res.formatType || ''})：成功 ${res.successCount} 条，失败 ${res.failedCount} 条`)
    ofdDialogVisible.value = false
    activePane.value = 'ofd'
    await loadOfdLogs()
    await load()
  } finally {
    ofdWorking.value = false
  }
}

async function onExportDividendOfd() {
  ofdWorking.value = true
  try {
    const res = await exportDividendOfd(undefined, undefined, ofdForm.format)
    ofdForm.fileName = res.fileName
    ofdForm.content = res.content
    ofdDialogVisible.value = true
    ElMessage.success(`已导出 03 分红报盘(${res.formatType || ofdForm.format}) ${res.recordCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onReconcileHoldingOfd() {
  if (!ofdForm.content.trim()) {
    ElMessage.warning('请粘贴 04 持仓对账文件内容')
    return
  }
  ofdWorking.value = true
  try {
    const res = await reconcileHoldingOfd({ fileName: ofdForm.fileName || undefined, content: ofdForm.content })
    ElMessage.success(`持仓核对完成：总 ${res.recordCount} 条，一致 ${res.matchedCount} 条，差异 ${res.mismatchCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onExportAccountOfd() {
  ofdWorking.value = true
  try {
    const res = await exportAccountOfd(ofdForm.accountAction, undefined, ofdForm.format)
    ofdForm.fileName = res.fileName
    ofdForm.content = res.content
    ofdDialogVisible.value = true
    ElMessage.success(`已导出 A1 账户申请(${ofdForm.accountAction}/${res.formatType}) ${res.recordCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onImportAccountConfirmOfd() {
  if (!ofdForm.content.trim()) {
    ElMessage.warning('请粘贴 A2 账户确认回盘内容')
    return
  }
  ofdWorking.value = true
  try {
    const res = await importAccountConfirmOfd({ fileName: ofdForm.fileName || undefined, content: ofdForm.content })
    ElMessage.success(`A2 账户确认导入完成：成功 ${res.successCount} 条，失败 ${res.failedCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onExportNavParamOfd() {
  ofdWorking.value = true
  try {
    const res = await exportNavParamOfd(undefined, ofdForm.format)
    ofdForm.fileName = res.fileName
    ofdForm.content = res.content
    ofdDialogVisible.value = true
    ElMessage.success(`已导出 05 净值参数 ${res.recordCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onImportNavParamOfd() {
  if (!ofdForm.content.trim()) {
    ElMessage.warning('请粘贴 05 净值参数报文内容')
    return
  }
  ofdWorking.value = true
  try {
    const res = await importNavParamOfd({ fileName: ofdForm.fileName || undefined, content: ofdForm.content })
    ElMessage.success(`05 净值参数导入完成：成功 ${res.successCount} 条，失败 ${res.failedCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onExportDividendParamOfd() {
  ofdWorking.value = true
  try {
    const res = await exportDividendParamOfd(undefined, undefined, ofdForm.format)
    ofdForm.fileName = res.fileName
    ofdForm.content = res.content
    ofdDialogVisible.value = true
    ElMessage.success(`已导出 06 分红参数 ${res.recordCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onImportDividendParamOfd() {
  if (!ofdForm.content.trim()) {
    ElMessage.warning('请粘贴 06 分红参数报文内容')
    return
  }
  ofdWorking.value = true
  try {
    const res = await importDividendParamOfd({ fileName: ofdForm.fileName || undefined, content: ofdForm.content })
    ElMessage.success(`06 分红参数导入完成：成功 ${res.successCount} 条，失败 ${res.failedCount} 条`)
    activePane.value = 'ofd'
    await loadOfdLogs()
  } finally {
    ofdWorking.value = false
  }
}

async function onPushOfdSftp() {
  ofdWorking.value = true
  try {
    const res = await pushOfdSftp({ format: ofdForm.format })
    ElMessage.success(`已通过 ${res.channelMode} 推送报盘与索引 ${res.indexFileName}`)
    activePane.value = 'ofd'
    await loadOfdLogs()
    await loadOfdSftpStatus()
  } finally {
    ofdWorking.value = false
  }
}

async function onPullOfdSftp() {
  ofdWorking.value = true
  try {
    const res = await pullOfdSftp()
    ElMessage.success(`自动接收完成(${res.channelMode})：处理 ${res.processedCount} 个文件，失败 ${res.failedCount}，归档 ${res.archivedCount}`)
    activePane.value = 'ofd'
    await loadOfdLogs()
    await loadOfdSftpStatus()
    await load()
  } finally {
    ofdWorking.value = false
  }
}

async function onDispatchOfdApply() {
  ofdWorking.value = true
  try {
    const res = await dispatchOfdApply()
    ElMessage.success(`外接 TA 联调发送完成：${JSON.stringify(res)}`)
    activePane.value = 'ofd'
    await loadOfdLogs()
    await load()
  } finally {
    ofdWorking.value = false
  }
}

onMounted(async () => {
  applyRouteTab()
  await load()
  loadHugeDecisions().catch(() => {})
  loadAccruals().catch(() => {})
  loadFeeAccruals().catch(() => {})
  loadEodLogs().catch(() => {})
  loadOfdLogs().catch(() => {})
  loadOfdSftpStatus().catch(() => {})
})
</script>

<template>
  <div>
    <div class="kpi-grid">
      <div class="kpi card">
        <div class="kpi-label">今日确认笔数</div>
        <div class="kpi-value num info">{{ summary.count }}</div>
      </div>
      <div class="kpi card">
        <div class="kpi-label">今日确认份额</div>
        <div class="kpi-value num">{{ fmt(summary.shares) }}</div>
      </div>
      <div class="kpi card">
        <div class="kpi-label">今日确认金额（元）</div>
        <div class="kpi-value num gold">¥{{ fmtMoney(summary.amount) }}</div>
      </div>
      <div class="kpi card">
        <div class="kpi-label">今日费用（元）</div>
        <div class="kpi-value num">¥{{ fmtMoney(summary.fee) }}</div>
      </div>
    </div>

    <div class="toolbar card">
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="primary" :loading="batchRunning" @click="onBatchConfirm">
        T+1 批量确认登记
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="warning" plain @click="onDailyCheck">
        日终核对
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="danger" plain @click="openHugeDialog">
        巨额赎回处置
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="success" plain @click="openYieldDialog">
        货币收益结转
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:adjust')" plain @click="openAdjustDialog">
        人工调账
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" plain :loading="feeAccrualRunning" @click="onRunFeeAccrual">
        费用日计提
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:eod')" type="primary" plain :loading="eodRunning" @click="onRunFullEod">
        执行日终批处理
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:query')" plain :loading="ofdWorking" @click="onExportApplyOfd">
        OFD 01 导出
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:ofd')" plain @click="ofdDialogVisible = true">
        OFD 02 报盘
      </el-button>
      <div class="toolbar-spacer" />
      <el-radio-group v-model="activePane">
        <el-radio-button value="confirm">确认记录</el-radio-button>
        <el-radio-button value="ledger">份额台账</el-radio-button>
        <el-radio-button value="huge" @click="loadHugeDecisions">巨额赎回记录</el-radio-button>
        <el-radio-button value="accrual" @click="loadAccruals">货币结转流水</el-radio-button>
        <el-radio-button value="feeAccrual" @click="loadFeeAccruals">费用计提</el-radio-button>
        <el-radio-button value="eod" @click="loadEodLogs">日终批处理</el-radio-button>
        <el-radio-button value="ofd" @click="loadOfdLogs">OFD 报盘</el-radio-button>
      </el-radio-group>
    </div>

    <!-- 确认记录 -->
    <div v-show="activePane === 'confirm'" class="table card">
      <el-table v-loading="loading" :data="confirms" stripe>
        <el-table-column prop="confirmNo" label="确认编号" width="128" show-overflow-tooltip />
        <el-table-column label="业务类型" width="84">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as TaConfirm).bizType === 0 ? 'purchase' : (row as TaConfirm).bizType === 1 ? 'redeem' : 'reinvest'">
              {{ CONFIRM_BIZ[(row as TaConfirm).bizType] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="orderNo" label="订单号" width="128" show-overflow-tooltip />
        <el-table-column prop="customerName" label="客户" width="76" show-overflow-tooltip />
        <el-table-column prop="productName" label="产品" min-width="96" show-overflow-tooltip />
        <el-table-column label="净值" width="70" align="right">
          <template #default="{ row }">
            <span class="num">{{ Number((row as TaConfirm).nav).toFixed(4) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="确认份额" width="86" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as TaConfirm).confirmShares) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="确认金额" width="90" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as TaConfirm).confirmAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="费用" width="66" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as TaConfirm).fee) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="applyDate" label="申请日" width="92" />
        <el-table-column prop="confirmDate" label="确认日" width="92" />
        <el-table-column label="状态" width="66" align="center">
          <template #default="{ row }">
            <el-tag
              :type="(row as TaConfirm).status === 0 ? 'success' : (row as TaConfirm).status === 1 ? 'info' : 'danger'"
              size="small"
            >
              {{ CONFIRM_STATUS_LABEL[(row as TaConfirm).status] || '未知' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="72" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('ta:adjust') && (row as TaConfirm).status === 0 && (row as TaConfirm).bizType !== 8"
              link
              type="danger"
              @click="openReverseDialog(row as TaConfirm)"
            >
              红冲
            </el-button>
            <span v-else-if="(row as TaConfirm).originConfirmNo" style="font-size: 12px; color: var(--text-2)">
              原单 {{ (row as TaConfirm).originConfirmNo }}
            </span>
            <span v-else>—</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="confirmQuery.pageNo"
        v-model:page-size="confirmQuery.pageSize"
        :total="confirmTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 份额台账（期初→变动→期末） -->
    <div v-show="activePane === 'ledger'" class="table card">
      <el-select
        v-model="ledgerQuery.bizType"
        placeholder="业务类型"
        clearable
        style="width: 140px; margin-bottom: 12px"
        @change="load"
      >
        <el-option v-for="(label, i) in LEDGER_BIZ" :key="i" :label="label" :value="i" />
      </el-select>
      <el-table v-loading="loading" :data="entries" stripe>
        <el-table-column prop="bizDate" label="业务日期" width="110" />
        <el-table-column label="业务类型" width="100">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as LedgerEntry).bizType === 0 ? 'purchase' : (row as LedgerEntry).bizType === 1 ? 'redeem' : 'reinvest'">
              {{ LEDGER_BIZ[(row as LedgerEntry).bizType] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="confirmNo" label="确认编号" width="160" />
        <el-table-column label="变动份额" width="120" align="right">
          <template #default="{ row }">
            <span class="num" :class="Number((row as LedgerEntry).changeShares) >= 0 ? 'up' : 'down'">
              {{ Number((row as LedgerEntry).changeShares) >= 0 ? '+' : '' }}{{ fmt((row as LedgerEntry).changeShares) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="变动后份额" width="120" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as LedgerEntry).afterShares) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="适用净值" width="95" align="right">
          <template #default="{ row }">
            <span class="num">{{ (row as LedgerEntry).nav ? Number((row as LedgerEntry).nav).toFixed(4) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="发生金额" width="120" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as LedgerEntry).amount) }}</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="ledgerQuery.pageNo"
        v-model:page-size="ledgerQuery.pageSize"
        :total="ledgerTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 巨额赎回处置记录 -->
    <div v-show="activePane === 'huge'" class="table card">
      <el-table :data="hugeDecisions" stripe>
        <el-table-column prop="tradeDate" label="交易日" width="105" />
        <el-table-column prop="productName" label="产品" min-width="150" show-overflow-tooltip />
        <el-table-column label="上日总份额" width="115" align="right">
          <template #default="{ row }"><span class="num">{{ fmt(row.prevTotalShares) }}</span></template>
        </el-table-column>
        <el-table-column label="净赎回 / 比例" width="135" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt(row.netRedeemShares) }} ({{ (Number(row.ratio) * 100).toFixed(2) }}%)</span>
          </template>
        </el-table-column>
        <el-table-column prop="policy" label="处置策略" width="95" />
        <el-table-column label="确认 / 顺延 / 取消份额" min-width="190" align="right">
          <template #default="{ row }">
            <span class="num">
              {{ fmt(row.confirmedShares) }} / {{ fmt(row.deferredShares) }} / {{ fmt(row.cancelledShares) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="95" />
      </el-table>
      <el-pagination
        v-model:current-page="hugeQuery.pageNo"
        v-model:page-size="hugeQuery.pageSize"
        :total="hugeTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadHugeDecisions"
      />
    </div>

    <!-- 货币基金每日结转流水 -->
    <div v-show="activePane === 'accrual'" class="table card">
      <div style="display: flex; gap: 8px; margin-bottom: 12px; align-items: center">
        <el-button v-if="userStore.hasPerm('ta:confirm')" plain :loading="yieldWorking" @click="openYieldDialog">
          录入万份收益 / 计提
        </el-button>
        <el-button v-if="userStore.hasPerm('ta:confirm')" type="primary" plain :loading="yieldWorking" @click="onCarryMonthlyYield">
          月末未付收益结转份额
        </el-button>
      </div>
      <el-table :data="accruals" stripe>
        <el-table-column prop="accrualDate" label="结转日期" width="110" />
        <el-table-column prop="productId" label="产品ID" width="90" />
        <el-table-column prop="customerId" label="客户ID" width="90" />
        <el-table-column prop="accrualMode" label="模式" width="130" />
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.settledFlag === 0 ? 'warning' : 'success'">
              {{ row.settledFlag === 0 ? '未结转' : '已结转' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="计息份额" width="120" align="right">
          <template #default="{ row }"><span class="num">{{ fmt(row.holdingShares) }}</span></template>
        </el-table-column>
        <el-table-column label="万份收益(元)" width="110" align="right">
          <template #default="{ row }"><span class="num">{{ Number(row.profit10k).toFixed(4) }}</span></template>
        </el-table-column>
        <el-table-column label="结转增发份额" width="130" align="right">
          <template #default="{ row }"><span class="num up">+{{ fmt(row.sharesGain, 4) }}</span></template>
        </el-table-column>
        <el-table-column prop="ledgerNo" label="关联台账流水" min-width="160" />
      </el-table>
      <el-pagination
        v-model:current-page="accrualQuery.pageNo"
        v-model:page-size="accrualQuery.pageSize"
        :total="accrualTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadAccruals"
      />
    </div>

    <!-- 产品费用日计提台账 -->
    <div v-show="activePane === 'feeAccrual'" class="table card">
      <div style="display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; align-items: center">
        <el-date-picker
          v-model="feeAccrualQuery.accrualDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="计提日期"
          clearable
          style="width: 150px"
        />
        <el-button type="primary" @click="loadFeeAccruals">查询</el-button>
        <el-button v-if="userStore.hasPerm('ta:confirm')" type="success" plain :loading="feeAccrualRunning" @click="onRunFeeAccrual">
          执行计提
        </el-button>
        <el-select v-model="feeSettleForm.periodType" style="width: 100px; margin-left: 8px">
          <el-option label="按月汇总" value="MONTH" />
          <el-option label="按季汇总" value="QUARTER" />
        </el-select>
        <el-input
          v-model="feeSettleForm.periodValue"
          :placeholder="feeSettleForm.periodType === 'QUARTER' ? '如 2026-Q4' : '如 2026-12'"
          clearable
          style="width: 130px"
        />
        <el-button v-if="userStore.hasPerm('ta:confirm')" type="warning" plain :loading="feeAccrualRunning" @click="onSettleProductFees">
          汇总生成划款单
        </el-button>
      </div>
      <el-table :data="feeAccruals" stripe>
        <el-table-column prop="accrualDate" label="计提日期" width="98" />
        <el-table-column prop="productCode" label="代码" width="76" />
        <el-table-column prop="productName" label="产品名称" min-width="115" show-overflow-tooltip />
        <el-table-column label="基准份额" width="96" align="right">
          <template #default="{ row }"><span class="num">{{ fmt(row.totalShares) }}</span></template>
        </el-table-column>
        <el-table-column label="净值" width="68" align="right">
          <template #default="{ row }"><span class="num">{{ Number(row.nav).toFixed(4) }}</span></template>
        </el-table-column>
        <el-table-column label="管理费(元)" width="88" align="right">
          <template #default="{ row }"><span class="num">{{ fmtMoney(row.managementFeeFen) }}</span></template>
        </el-table-column>
        <el-table-column label="托管费(元)" width="88" align="right">
          <template #default="{ row }"><span class="num">{{ fmtMoney(row.custodianFeeFen) }}</span></template>
        </el-table-column>
        <el-table-column label="销售服务费" width="90" align="right">
          <template #default="{ row }"><span class="num">{{ fmtMoney(row.salesServiceFeeFen ?? '0') }}</span></template>
        </el-table-column>
        <el-table-column label="合计(元)" width="90" align="right">
          <template #default="{ row }"><span class="num gold">{{ fmtMoney(row.totalFeeFen) }}</span></template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="84" align="center" />
        <el-table-column prop="settlementBillNo" label="划款清算单号" width="132" show-overflow-tooltip />
      </el-table>
      <el-pagination
        v-model:current-page="feeAccrualQuery.pageNo"
        v-model:page-size="feeAccrualQuery.pageSize"
        :total="feeAccrualTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadFeeAccruals"
      />
    </div>

    <!-- 日终批处理执行日志 -->
    <div v-show="activePane === 'eod'" class="table card">
      <div style="display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; align-items: center">
        <el-date-picker v-model="eodQuery.bizDate" type="date" value-format="YYYY-MM-DD" placeholder="业务日期" clearable style="width: 150px" />
        <el-select v-model="eodQuery.stepCode" placeholder="步骤" clearable style="width: 165px">
          <el-option v-for="(lbl, code) in EOD_STEP_LABELS" :key="code" :label="lbl" :value="code" />
        </el-select>
        <el-button type="primary" @click="loadEodLogs">查询</el-button>
        <el-button v-if="userStore.hasPerm('ta:eod')" plain :loading="eodRunning" @click="onRunEodStep('NAV_SYNC')">单跑净值</el-button>
        <el-button v-if="userStore.hasPerm('ta:eod')" plain :loading="eodRunning" @click="onRunEodStep('AUTO_CANCEL_UNPAID')">超时撤单</el-button>
        <el-button v-if="userStore.hasPerm('ta:eod')" plain :loading="eodRunning" @click="onRunEodStep('AUTO_CONFIRM')">自动确认</el-button>
        <el-button v-if="userStore.hasPerm('ta:eod')" plain :loading="eodRunning" @click="onRunEodStep('AUTO_RECONCILE')">自动对账</el-button>
      </div>
      <el-table :data="eodLogs" stripe>
        <el-table-column prop="batchNo" label="批次号" width="136" show-overflow-tooltip />
        <el-table-column prop="bizDate" label="业务日" width="96" />
        <el-table-column label="步骤" width="128">
          <template #default="{ row }">{{ EOD_STEP_LABELS[row.stepCode] || row.stepCode }}</template>
        </el-table-column>
        <el-table-column prop="triggerType" label="触发" width="76" />
        <el-table-column label="状态" width="78" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 'SUCCESS' ? 'success' : row.status === 'FAILED' ? 'danger' : 'warning'" size="small">
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="处理/成功/失败" width="115" align="center">
          <template #default="{ row }">{{ row.processedCount }} / {{ row.successCount }} / {{ row.failedCount }}</template>
        </el-table-column>
        <el-table-column prop="costMs" label="耗时(ms)" width="76" align="right" />
        <el-table-column prop="summary" label="摘要" min-width="150" show-overflow-tooltip />
        <el-table-column prop="createTime" label="执行时间" width="150" />
      </el-table>
      <el-pagination
        v-model:current-page="eodQuery.pageNo"
        v-model:page-size="eodQuery.pageSize"
        :total="eodTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadEodLogs"
      />
    </div>

    <!-- 中登 OFD 报盘交换记录 -->
    <div v-show="activePane === 'ofd'" class="table card">
      <div
        v-if="ofdSftpStatus"
        style="display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin-bottom: 12px; padding: 10px 12px; border-radius: 6px; background: var(--el-fill-color-light)"
      >
        <el-tag :type="ofdSftpStatus.enabled ? 'success' : 'info'" size="small">
          SFTP 自动调度：{{ ofdSftpStatus.enabled ? '已开启' : '未开启' }}
        </el-tag>
        <span style="font-size: 12px; color: var(--el-text-color-secondary)">
          通道：{{ ofdSftpStatus.mode }} · 默认格式：{{ ofdSftpStatus.autoFormat }} ·
          待接收文件：{{ ofdSftpStatus.pendingDownloadCount ?? 0 }}
          <template v-if="!ofdSftpStatus.reachable && ofdSftpStatus.statusMessage">
            （{{ ofdSftpStatus.statusMessage }}）
          </template>
        </span>
        <div style="margin-left: auto; display: flex; gap: 8px">
          <el-button size="small" @click="loadOfdSftpStatus">刷新通道</el-button>
          <el-button v-if="userStore.hasPerm('ta:ofd')" size="small" type="primary" plain :loading="ofdWorking" @click="onPushOfdSftp">
            SFTP 推送日终报盘
          </el-button>
          <el-button v-if="userStore.hasPerm('ta:ofd')" size="small" type="success" plain :loading="ofdWorking" @click="onPullOfdSftp">
            SFTP 拉取并导入回盘
          </el-button>
        </div>
      </div>
      <div style="display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; align-items: center">
        <el-select v-model="ofdQuery.fileType" placeholder="文件类型" clearable style="width: 145px">
          <el-option label="A1 账户申请" value="A1" />
          <el-option label="A2 账户确认" value="A2" />
          <el-option label="01 申请报盘" value="01" />
          <el-option label="02 确认报盘" value="02" />
          <el-option label="03 分红报盘" value="03" />
          <el-option label="04 持仓对账" value="04" />
          <el-option label="05 净值参数" value="05" />
          <el-option label="06 分红参数" value="06" />
          <el-option label="IDX 索引文件" value="IDX" />
        </el-select>
        <el-select v-model="ofdQuery.direction" placeholder="方向" clearable style="width: 110px">
          <el-option label="导出" value="EXPORT" />
          <el-option label="导入" value="IMPORT" />
          <el-option label="联调发送" value="DISPATCH" />
        </el-select>
        <el-button type="primary" @click="loadOfdLogs">查询</el-button>
        <el-button v-if="userStore.hasPerm('ta:ofd')" plain :loading="ofdWorking" @click="onExportAccountOfd">
          导出 A1 账户报盘
        </el-button>
        <el-button v-if="userStore.hasPerm('ta:query')" type="success" plain :loading="ofdWorking" @click="onExportConfirmOfd">
          导出 02 确认报盘
        </el-button>
        <el-button v-if="userStore.hasPerm('ta:query')" type="warning" plain :loading="ofdWorking" @click="onExportDividendOfd">
          导出 03 分红报盘
        </el-button>
        <el-button v-if="userStore.hasPerm('ta:ofd')" plain :loading="ofdWorking" @click="ofdDialogVisible = true">
          定长/标准 OFD 工作台
        </el-button>
      </div>
      <el-table :data="ofdLogs" stripe>
        <el-table-column prop="batchNo" label="批次号" width="150" />
        <el-table-column prop="fileType" label="类型" width="65" align="center" />
        <el-table-column prop="direction" label="方向" width="80" align="center" />
        <el-table-column prop="formatType" label="格式" width="100" align="center" />
        <el-table-column prop="channelMode" label="通道" width="95" align="center" />
        <el-table-column prop="fileName" label="文件名" width="210" show-overflow-tooltip />
        <el-table-column prop="bizDate" label="业务日" width="105" />
        <el-table-column label="总 / 成功 / 失败" width="120" align="center">
          <template #default="{ row }">{{ row.recordCount }} / {{ row.successCount }} / {{ row.failedCount }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="90" />
        <el-table-column prop="createTime" label="时间" width="165" />
      </el-table>
      <el-pagination
        v-model:current-page="ofdQuery.pageNo"
        v-model:page-size="ofdQuery.pageSize"
        :total="ofdTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadOfdLogs"
      />
    </div>

    <!-- 巨额赎回检测与处置弹窗 -->
    <el-dialog v-model="hugeDialogVisible" title="巨额赎回检测与比例/顺延处置" width="520px">
      <el-form label-width="96px">
        <el-form-item label="基金产品">
          <el-select v-model="hugeForm.productId" filterable style="width: 100%">
            <el-option v-for="p in products" :key="p.id" :label="`${p.shortName || p.name} (${p.productCode})`" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="申请交易日">
          <el-date-picker v-model="hugeForm.tradeDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
          <el-button type="primary" plain style="margin-left: 8px" :loading="hugeWorking" @click="onCheckHuge">检测触发</el-button>
        </el-form-item>
        <el-form-item label="处置策略">
          <el-radio-group v-model="hugeForm.policy">
            <el-radio value="PRORATA">按比例确认(剩余顺延/撤销)</el-radio>
            <el-radio value="DEFER">超额顺延下一交易日</el-radio>
            <el-radio value="CANCEL">取消超额赎回</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-descriptions v-if="hugeCheckResult" :column="2" border size="small">
          <el-descriptions-item label="是否触发">
            <el-tag :type="hugeCheckResult.triggered ? 'danger' : 'success'">
              {{ hugeCheckResult.triggered ? '已触发巨额赎回' : '未超过阈值' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="净赎回比例">
            {{ (Number(hugeCheckResult.ratio) * 100).toFixed(2) }}% (阈值 {{ (Number(hugeCheckResult.threshold) * 100).toFixed(2) }}%)
          </el-descriptions-item>
          <el-descriptions-item label="上日总份额">{{ fmt(hugeCheckResult.prevTotalShares) }}</el-descriptions-item>
          <el-descriptions-item label="当日可确认限额">{{ fmt(hugeCheckResult.quotaShares) }}</el-descriptions-item>
          <el-descriptions-item label="申请赎回">{{ fmt(hugeCheckResult.redeemAppliedShares) }}</el-descriptions-item>
          <el-descriptions-item label="申请申购">{{ fmt(hugeCheckResult.purchaseAppliedShares) }}</el-descriptions-item>
        </el-descriptions>
      </el-form>
      <template #footer>
        <el-button @click="hugeDialogVisible = false">关闭</el-button>
        <el-button type="danger" :disabled="!hugeCheckResult?.triggered" :loading="hugeWorking" @click="onProcessHuge">执行处置</el-button>
      </template>
    </el-dialog>

    <!-- 货币基金收益结转弹窗 -->
    <el-dialog v-model="yieldDialogVisible" title="货币型基金每日收益结转" width="460px">
      <el-form label-width="110px">
        <el-form-item label="货币基金">
          <el-select v-model="yieldForm.productId" filterable style="width: 100%">
            <el-option v-for="p in moneyFunds" :key="p.id" :label="`${p.shortName || p.name} (${p.productCode})`" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="结转日期">
          <el-date-picker v-model="yieldForm.yieldDate" type="date" value-format="YYYY-MM-DD" style="width: 220px" />
        </el-form-item>
        <el-form-item label="每万份收益(元)">
          <el-input-number v-model="yieldForm.profit10k" :precision="4" :step="0.01" :min="0.0001" style="width: 220px" />
        </el-form-item>
        <el-form-item label="7日年化(%)">
          <el-input-number v-model="yieldForm.annualized7d" :precision="4" :step="0.05" :min="0" style="width: 220px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="yieldDialogVisible = false">取消</el-button>
        <el-button type="warning" plain :loading="yieldWorking" @click="onAccrueUnpaidYield">计提未付收益</el-button>
        <el-button type="primary" :loading="yieldWorking" @click="onSettleYield">执行日结转</el-button>
      </template>
    </el-dialog>

    <!-- 交易红冲弹窗 -->
    <el-dialog v-model="reverseDialogVisible" :title="`交易红冲 · ${reverseTarget?.confirmNo || ''}`" width="460px">
      <el-form label-width="96px">
        <el-form-item label="原确认单">
          <span>{{ reverseTarget?.productName }} · {{ fmt(reverseTarget?.confirmShares) }} 份 · 净值 {{ reverseTarget?.nav }}</span>
        </el-form-item>
        <el-form-item label="退回资金">
          <el-switch v-model="reverseForm.refundCash" active-text="联动退回/作废结算资金" inactive-text="仅冲正份额" />
        </el-form-item>
        <el-form-item label="红冲原因" required>
          <el-input v-model="reverseForm.reason" type="textarea" :rows="3" placeholder="请输入错账冲正原因" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="reverseDialogVisible = false">取消</el-button>
        <el-button type="danger" :loading="reverseWorking" @click="onReverseSubmit">确认红冲</el-button>
      </template>
    </el-dialog>

    <!-- 人工份额调账弹窗 -->
    <el-dialog v-model="adjustDialogVisible" title="人工份额调账（正/负调整）" width="480px">
      <el-form label-width="96px">
        <el-form-item label="客户" required>
          <el-select v-model="adjustForm.customerId" filterable style="width: 100%">
            <el-option v-for="c in customers" :key="c.id" :label="`${c.name} (${c.customerNo})`" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="基金产品" required>
          <el-select v-model="adjustForm.productId" filterable style="width: 100%">
            <el-option v-for="p in products" :key="p.id" :label="`${p.shortName || p.name} (${p.productCode})`" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="调账份额" required>
          <el-input-number v-model="adjustForm.deltaShares" :precision="4" :step="10" style="width: 220px" />
        </el-form-item>
        <el-form-item label="对应金额(元)">
          <el-input-number v-model="adjustForm.deltaAmountYuan" :precision="2" :step="100" style="width: 220px" />
        </el-form-item>
        <el-form-item label="参考净值">
          <el-input-number v-model="adjustForm.nav" :precision="4" :step="0.01" :min="0.0001" style="width: 220px" />
        </el-form-item>
        <el-form-item label="调账原因" required>
          <el-input v-model="adjustForm.reason" placeholder="请输入调账依据" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="adjustDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="adjustWorking" @click="onAdjustSubmit">提交调账</el-button>
      </template>
    </el-dialog>

    <!-- 中登 OFD 报盘导入/导出弹窗 -->
    <el-dialog v-model="ofdDialogVisible" title="中登 / 外接 TA 标准报盘工作台（支持定长 GBK 与管道符）" width="780px">
      <el-form label-width="88px">
        <div style="display: flex; gap: 16px; flex-wrap: wrap">
          <el-form-item label="报文格式" style="flex: 1; min-width: 240px">
            <el-radio-group v-model="ofdForm.format">
              <el-radio-button value="FIXED_GBK">中登定长 GBK</el-radio-button>
              <el-radio-button value="PIPE">管道符(|)</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="账户动作" style="flex: 1; min-width: 240px">
            <el-select v-model="ofdForm.accountAction" style="width: 180px">
              <el-option label="001 开户申请" value="OPEN" />
              <el-option label="002 销户申请" value="CLOSE" />
              <el-option label="003 资料修改" value="MODIFY" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="文件名">
          <el-input v-model="ofdForm.fileName" />
        </el-form-item>
        <el-form-item label="报盘正文">
          <el-input
            v-model="ofdForm.content"
            type="textarea"
            :rows="10"
            placeholder="支持 OFDCFDAT 定长 GBK 标准报文、OFDCFIDX 索引报文及管道符简化格式"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <div style="display: flex; flex-wrap: wrap; gap: 8px; justify-content: flex-end">
          <el-button plain :loading="ofdWorking" @click="onExportAccountOfd">导出 A1 账户</el-button>
          <el-button plain :loading="ofdWorking" @click="onExportApplyOfd">导出 01 申请</el-button>
          <el-button plain :loading="ofdWorking" @click="onExportConfirmOfd">导出 02 确认</el-button>
          <el-button plain :loading="ofdWorking" @click="onExportDividendOfd">导出 03 分红</el-button>
          <el-button plain :loading="ofdWorking" @click="onExportNavParamOfd">导出 05 净值</el-button>
          <el-button plain :loading="ofdWorking" @click="onExportDividendParamOfd">导出 06 分红参数</el-button>
          <el-button type="warning" plain :loading="ofdWorking" @click="onDispatchOfdApply">HTTP 发送 01</el-button>
          <el-button type="info" plain :loading="ofdWorking" @click="onImportAccountConfirmOfd">导入 A2 账户确认</el-button>
          <el-button type="success" plain :loading="ofdWorking" @click="onReconcileHoldingOfd">导入 04 持仓对账</el-button>
          <el-button type="primary" plain :loading="ofdWorking" @click="onImportNavParamOfd">导入 05 净值</el-button>
          <el-button type="primary" plain :loading="ofdWorking" @click="onImportDividendParamOfd">导入 06 分红参数</el-button>
          <el-button type="primary" :loading="ofdWorking" @click="onImportConfirmOfd">导入 02 确认回盘</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
}

.kpi {
  padding: 14px 16px;
  border-left: 3px solid var(--blue-600);
}

.kpi-label {
  font-size: 12px;
  color: var(--text-2);
  font-weight: 500;
}

.kpi-value {
  font-size: 21px;
  font-weight: 700;
  margin-top: 6px;
}

.kpi-value.gold {
  color: var(--gold-500);
}

.kpi-value.info {
  color: var(--blue-600);
}

.toolbar-spacer {
  flex: 1;
}
</style>
