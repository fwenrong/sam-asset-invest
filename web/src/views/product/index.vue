<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as echarts from 'echarts'
import { CHART_AXIS_COLOR, CHART_GRID_LINE_COLOR, CHART_TOOLTIP_STYLE } from '@/styles/chart-theme'
import { useUserStore } from '@/stores/user'
import { localToday } from '@/utils/date'
import {
  addNav,
  createProduct,
  getFeeTiers,
  getNavChannels,
  getNavCorrectionPage,
  getProductDetail,
  getProductPage,
  previewNavCorrection,
  saveProductRules,
  submitNavCorrection,
  syncNav,
  updateNavChannelConfig,
  updateProduct,
  updateProductStatus,
  type NavChannelItem,
  type NavCorrectionPreview,
  type ProductFeeTier,
  type ProductRow,
  type ProductSave,
} from '@/api/product'
import { getPlanPage, type DividendPlan } from '@/api/dividend'
import {
  establishIpo,
  failIpo,
  getRaiseSummary,
  initiateLiquidation,
  previewLiquidation,
  submitLiquidationApproval,
  type LiquidationPreviewResp,
  type RaiseSummaryResp,
} from '@/api/ta'
import BankSelect from '@/components/BankSelect.vue'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()
const route = useRoute()

const TYPE_LABELS = ['股票型', '债券型', '混合型', '货币型', '指数型', 'QDII']
const STATUS_LABELS = ['正常', '暂停申购', '清算中', '募集中', '封闭期', '募集失败', '已清盘']
const STATUS_CLASS = ['ok', 'warn', 'frozen', 'info', 'warn', 'frozen', 'frozen']

const loading = ref(false)
const rows = ref<ProductRow[]>([])
const total = ref(0)

const query = reactive({
  pageNo: 1,
  pageSize: 10,
  keyword: '',
  type: undefined as number | undefined,
  status: undefined as number | undefined,
})

async function load() {
  loading.value = true
  try {
    const data = await getProductPage({ ...query })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

/** 金额展示：后端存分，统一转元（规模 scale 为分）；净值/费率不适用 */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

/* ---------- 详情抽屉 + 净值走势 ---------- */
const drawerVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<ProductRow | null>(null)
const dividendPlans = ref<DividendPlan[]>([])
let chart: echarts.ECharts | null = null

async function openDetail(row: ProductRow) {
  drawerVisible.value = true
  detailLoading.value = true
  try {
    const [d, plans] = await Promise.all([
      getProductDetail(row.id),
      getPlanPage({ pageNo: 1, pageSize: 10, productId: row.id }),
    ])
    detail.value = d
    dividendPlans.value = plans.list
    await nextTick()
    renderNavChart()
  } finally {
    detailLoading.value = false
  }
}

function renderNavChart() {
  const el = document.getElementById('nav-chart')
  if (!el || !detail.value?.navHistory?.length) return
  chart?.dispose()
  chart = echarts.init(el)
  const history = detail.value.navHistory
  chart.setOption({
    grid: { left: 46, right: 16, top: 28, bottom: 24 },
    legend: { top: 0, left: 0, itemWidth: 12, itemHeight: 3, textStyle: { fontSize: 11, color: CHART_AXIS_COLOR } },
    tooltip: {
      trigger: 'axis',
      ...CHART_TOOLTIP_STYLE,
      axisPointer: { type: 'cross', lineStyle: { color: '#94A3B8', type: 'dashed' } },
    },
    xAxis: {
      type: 'category',
      data: history.map((p) => p.navDate),
      boundaryGap: false,
      axisLine: { lineStyle: { color: CHART_GRID_LINE_COLOR } },
      axisLabel: { fontSize: 10.5, color: CHART_AXIS_COLOR },
    },
    yAxis: {
      type: 'value',
      scale: true,
      splitLine: { lineStyle: { type: 'dashed', color: CHART_GRID_LINE_COLOR } },
      axisLabel: { fontSize: 10.5, color: CHART_AXIS_COLOR },
    },
    series: [
      {
        name: '单位净值',
        type: 'line',
        smooth: 0.15,
        symbol: 'circle',
        symbolSize: 4,
        data: history.map((p) => Number(p.nav)),
        lineStyle: { width: 2, color: '#1D4ED8' },
        itemStyle: { color: '#1D4ED8' },
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: 'rgba(29,78,216,0.14)' },
            { offset: 1, color: 'rgba(29,78,216,0.01)' },
          ]),
        },
      },
      {
        name: '累计净值',
        type: 'line',
        smooth: 0.15,
        symbol: 'none',
        data: history.map((p) => Number(p.navAcc)),
        lineStyle: { width: 1.5, type: 'dashed', color: '#B4781E' },
        itemStyle: { color: '#B4781E' },
      },
    ],
  })
}

onBeforeUnmount(() => chart?.dispose())

/* ---------- 新增 / 编辑 ---------- */
const dialogVisible = ref(false)
const dialogTitle = ref('新增产品')
const saving = ref(false)
const formRef = ref()
const form = reactive<ProductSave>({
  productCode: '',
  name: '',
  shortName: '',
  type: 2,
  riskLevel: 'R2',
  status: 0,
  raiseStartDate: '',
  raiseEndDate: '',
  closedEndDate: '',
  raiseInterestRate: '0.0035',
  manager: '',
  custodian: '',
  feePurchase: '0.0150',
  feeRedeem: '0.0050',
  feeManagement: '0.0120',
  feeCustodian: '0.0020',
  feeSalesService: '0.0000',
  shareClass: 'A',
  estDate: '',
  remark: '',
  raiseBankName: '',
  raiseBankAccountNo: '',
  raiseBankAccountName: '',
  raiseBankNo: '',
  productBankName: '',
  productBankAccountNo: '',
  productBankAccountName: '',
  productBankNo: '',
})

const rules = {
  productCode: [
    { required: true, message: '请输入产品代码', trigger: 'blur' },
    { pattern: /^\d{6}$/, message: '产品代码须为 6 位数字', trigger: 'blur' },
  ],
  name: [{ required: true, message: '请输入产品名称', trigger: 'blur' }],
}

/** 费率用数字输入框，单独持有 number 类型 */
const feeForm = reactive({ feePurchase: 0.015, feeRedeem: 0.005, feeManagement: 0.012, feeCustodian: 0.002, feeSalesService: 0 })

function openCreate() {
  dialogTitle.value = '新增产品'
  Object.assign(form, {
    id: undefined,
    productCode: '',
    name: '',
    shortName: '',
    type: 2,
    shareClass: 'A',
    riskLevel: 'R2',
    status: 0,
    raiseStartDate: '',
    raiseEndDate: '',
    closedEndDate: '',
    raiseInterestRate: '0.0035',
    manager: '',
    custodian: '',
    estDate: '',
    remark: '',
    raiseBankName: '',
    raiseBankAccountNo: '',
    raiseBankAccountName: '',
    raiseBankNo: '',
    productBankName: '',
    productBankAccountNo: '',
    productBankAccountName: '',
    productBankNo: '',
  })
  Object.assign(feeForm, { feePurchase: 0.015, feeRedeem: 0.005, feeManagement: 0.012, feeCustodian: 0.002, feeSalesService: 0 })
  dialogVisible.value = true
}

function openEdit(row: ProductRow) {
  dialogTitle.value = '编辑产品'
  Object.assign(form, {
    id: row.id,
    productCode: row.productCode,
    name: row.name,
    shortName: row.shortName,
    type: row.type,
    shareClass: row.shareClass || 'A',
    riskLevel: row.riskLevel,
    status: row.status ?? 0,
    raiseStartDate: row.raiseStartDate || '',
    raiseEndDate: row.raiseEndDate || '',
    closedEndDate: row.closedEndDate || '',
    raiseInterestRate: row.raiseInterestRate || '0.0035',
    manager: row.manager,
    custodian: row.custodian,
    estDate: row.estDate,
    remark: row.remark,
    raiseBankName: row.raiseBankName || '',
    raiseBankAccountNo: row.raiseBankAccountNo || '',
    raiseBankAccountName: row.raiseBankAccountName || '',
    raiseBankNo: row.raiseBankNo || '',
    productBankName: row.productBankName || '',
    productBankAccountNo: row.productBankAccountNo || '',
    productBankAccountName: row.productBankAccountName || '',
    productBankNo: row.productBankNo || '',
  })
  Object.assign(feeForm, {
    feePurchase: Number(row.feePurchase),
    feeRedeem: Number(row.feeRedeem),
    feeManagement: Number(row.feeManagement),
    feeCustodian: Number(row.feeCustodian ?? 0.002),
    feeSalesService: Number(row.feeSalesService ?? 0),
  })
  dialogVisible.value = true
}

async function save() {
  if (formRef.value) {
    const valid = await formRef.value.validate().catch(() => false)
    if (!valid) return
  }
  saving.value = true
  try {
    const payload: ProductSave = {
      ...form,
      feePurchase: String(feeForm.feePurchase),
      feeRedeem: String(feeForm.feeRedeem),
      feeManagement: String(feeForm.feeManagement),
      feeCustodian: String(feeForm.feeCustodian),
      feeSalesService: String(feeForm.feeSalesService),
    }
    if (form.id) {
      await updateProduct(payload)
      ElMessage.success('产品已更新')
    } else {
      await createProduct(payload)
      ElMessage.success('产品已创建')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

/* ---------- 暂停 / 恢复申购 / 募集成立 ---------- */
async function togglePurchase(row: ProductRow) {
  const next = row.status === 0 ? 1 : 0
  const label = row.status === 4 ? '解除封闭期并恢复正常交易' : next === 1 ? '暂停申购' : '恢复申购'
  await ElMessageBox.confirm(`确认将「${row.shortName || row.name}」${label}？`, '提示', { type: 'warning' })
  await updateProductStatus(row.id, next)
  ElMessage.success(`已${label}`)
  await load()
}

async function onEstablishIpo(row: ProductRow) {
  const today = localToday()
  const { value } = await ElMessageBox.prompt(
    `将为「${row.shortName || row.name}」按面值 1.0000 统一折算认购份额并计算募集期利息（若已设封闭期截止日将自动进入封闭期）`,
    '基金募集成立折算',
    { inputValue: today, inputPlaceholder: '成立日期 YYYY-MM-DD', type: 'warning' },
  )
  const res = await establishIpo(row.id, value || today)
  ElMessage.success(`募集成立完成：折算 ${res.convertedCount} 笔、失败 ${res.failedCount} 笔，合计 ${Number(res.totalShares).toFixed(2)} 份`)
  await load()
}

/* ---------- 募集进度 / 失败自动退款 ---------- */
const raiseDialogVisible = ref(false)
const raiseLoading = ref(false)
const raiseFailing = ref(false)
const raiseSummary = ref<RaiseSummaryResp | null>(null)
const raiseFailForm = reactive({ reason: '未达到基金合同约定最低成立规模/户数门槛，触发全额退款', refundDate: '' })

async function openRaiseDialog(row: ProductRow) {
  raiseDialogVisible.value = true
  raiseLoading.value = true
  raiseFailForm.refundDate = localToday()
  try {
    raiseSummary.value = await getRaiseSummary(row.id)
  } finally {
    raiseLoading.value = false
  }
}

async function onFailIpoRefund() {
  if (!raiseSummary.value) return
  await ElMessageBox.confirm(
    `确认判定「${raiseSummary.value.productName}」募集失败并触发自动退款？未缴款单将自动撤单解冻，已缴款认购单将退还本金及募集期利息并置为「募集失败」。`,
    '募集失败自动退款确认',
    { type: 'warning' },
  )
  raiseFailing.value = true
  try {
    const res = await failIpo(raiseSummary.value.productId, raiseFailForm.reason, raiseFailForm.refundDate || undefined)
    ElMessage.success(`退款完成：撤未缴款 ${res.cancelledSubmitCount} 笔、退款 ${res.refundedPaidCount} 笔（含息 ${fenToYuan(res.totalRefundFen)}）`)
    raiseDialogVisible.value = false
    await load()
  } finally {
    raiseFailing.value = false
  }
}

/* ---------- 产品清盘二阶段流程（发起冻结 -> 复核结算） ---------- */
async function onInitiateLiquidation(row: ProductRow) {
  const today = localToday()
  const { value } = await ElMessageBox.prompt(
    `发起清盘将把「${row.shortName || row.name}」冻结为「清算中」，停止新申赎并自动撤销未缴款/待确认委托。请输入清盘原因：`,
    '发起产品清盘冻结',
    { inputValue: '基金份额持有人大会决议终止基金合同清盘', inputPlaceholder: '清盘原因', type: 'warning' },
  )
  const res = await initiateLiquidation(row.id, today, value || '发起产品清盘')
  ElMessage.success(`已进入清算中：撤销待处理委托 ${res.cancelledSubmitCount} 笔${res.blockingOrderCount > 0 ? `，尚余 ${res.blockingOrderCount} 笔在途单需先确认` : '，可立即发起清盘结算复核'}`)
  await load()
}

const liqDialogVisible = ref(false)
const liqLoading = ref(false)
const liqSubmitting = ref(false)
const liqPreview = ref<LiquidationPreviewResp | null>(null)
const liqForm = reactive({
  productId: '',
  productName: '',
  liquidateDate: '',
  liquidateNav: undefined as number | undefined,
  reason: '基金清盘资产清算返还持有人',
})

async function openLiquidationDialog(row: ProductRow) {
  liqForm.productId = row.id
  liqForm.productName = row.shortName || row.name
  liqForm.liquidateDate = row.liquidateDate || localToday()
  liqForm.liquidateNav = Number(row.nav || 1)
  liqForm.reason = row.liquidateReason || '基金清盘资产清算返还持有人'
  liqDialogVisible.value = true
  await refreshLiquidationPreview()
}

async function refreshLiquidationPreview() {
  if (!liqForm.productId) return
  liqLoading.value = true
  try {
    liqPreview.value = await previewLiquidation(liqForm.productId, liqForm.liquidateNav)
  } finally {
    liqLoading.value = false
  }
}

async function onSubmitLiquidationApproval() {
  if (!liqForm.reason.trim()) {
    ElMessage.warning('请填写清盘结算原因')
    return
  }
  liqSubmitting.value = true
  try {
    await submitLiquidationApproval({
      productId: liqForm.productId,
      liquidateDate: liqForm.liquidateDate || undefined,
      liquidateNav: liqForm.liquidateNav ? String(liqForm.liquidateNav) : undefined,
      reason: liqForm.reason.trim(),
    })
    ElMessage.success('清盘结算工单已提交双人复核，请另一名复核人至「双人复核中心」批准执行')
    liqDialogVisible.value = false
    await load()
  } finally {
    liqSubmitting.value = false
  }
}

/* ---------- 录入净值 ---------- */
const navDialogVisible = ref(false)
const navForm = reactive({
  productId: '',
  productName: '',
  navDate: '',
  nav: undefined as number | undefined,
  navAcc: undefined as number | undefined,
})
const navSaving = ref(false)

function openNavDialog(row: ProductRow) {
  Object.assign(navForm, {
    productId: row.id,
    productName: row.shortName || row.name,
    navDate: localToday(),
    nav: undefined,
    navAcc: undefined,
  })
  navDialogVisible.value = true
}

async function saveNav() {
  if (!navForm.nav || navForm.nav <= 0) {
    ElMessage.warning('请输入有效的单位净值')
    return
  }
  navSaving.value = true
  try {
    await addNav({
      productId: navForm.productId,
      navDate: navForm.navDate,
      nav: String(navForm.nav),
      navAcc: navForm.navAcc ? String(navForm.navAcc) : undefined,
    })
    ElMessage.success('净值已录入')
    navDialogVisible.value = false
    await load()
  } finally {
    navSaving.value = false
  }
}

/* ---------- 正式净值更正（走双人复核工作流） ---------- */
const correctDialogVisible = ref(false)
const correctPreviewLoading = ref(false)
const correctSubmitting = ref(false)
const correctPreview = ref<NavCorrectionPreview | null>(null)
const correctForm = reactive({
  productId: '',
  productName: '',
  navDate: '',
  newNav: undefined as number | undefined,
  newNavAcc: undefined as number | undefined,
  reason: '',
})

function openCorrectDialog(row: ProductRow) {
  Object.assign(correctForm, {
    productId: row.id,
    productName: row.shortName || row.name,
    navDate: row.navDate || localToday(),
    newNav: row.nav ? Number(row.nav) : undefined,
    newNavAcc: row.navAcc ? Number(row.navAcc) : undefined,
    reason: '',
  })
  correctPreview.value = null
  correctDialogVisible.value = true
}

async function onPreviewCorrection() {
  if (!correctForm.productId || !correctForm.navDate || !correctForm.newNav || correctForm.newNav <= 0) {
    ElMessage.warning('请选择净值日并填写有效的新单位净值')
    return
  }
  correctPreviewLoading.value = true
  try {
    correctPreview.value = await previewNavCorrection({
      productId: correctForm.productId,
      navDate: correctForm.navDate,
      newNav: String(correctForm.newNav),
    })
  } finally {
    correctPreviewLoading.value = false
  }
}

async function onSubmitCorrection() {
  if (!correctForm.newNav || correctForm.newNav <= 0 || !correctForm.reason.trim()) {
    ElMessage.warning('请填写更正后单位净值与更正原因')
    return
  }
  correctSubmitting.value = true
  try {
    await submitNavCorrection({
      productId: correctForm.productId,
      navDate: correctForm.navDate,
      newNav: String(correctForm.newNav),
      newNavAcc: correctForm.newNavAcc ? String(correctForm.newNavAcc) : undefined,
      reason: correctForm.reason.trim(),
    })
    ElMessage.success('已提交正式净值更正复核工单，请由另一位复核人在「双人复核中心」审批通过后生效')
    correctDialogVisible.value = false
  } finally {
    correctSubmitting.value = false
  }
}

const correctionLedgerVisible = ref(false)
const correctionLogs = ref<any[]>([])
async function openCorrectionLogs(productId?: string) {
  const data = await getNavCorrectionPage({ productId, pageNo: 1, pageSize: 20 })
  correctionLogs.value = data.list || []
  correctionLedgerVisible.value = true
}

/* ---------- 交易限额与阶梯费率规则配置 ---------- */
const rulesDialogVisible = ref(false)
const rulesSaving = ref(false)
const rulesForm = reactive({
  productId: '',
  productName: '',
  forbidMismatch: 1,
  coolingPeriodHours: 0,
  minPurchaseYuan: 100,
  minAddPurchaseYuan: 100,
  maxSinglePurchaseYuan: undefined as number | undefined,
  dailyPurchaseLimitYuan: undefined as number | undefined,
  maxHoldingYuan: undefined as number | undefined,
  minRedeemShares: 1,
  minHoldingShares: 0,
  minEstablishYuan: undefined as number | undefined,
  minEstablishHolders: undefined as number | undefined,
  hugeRedeemEnabled: 0,
  hugeRedeemThresholdPct: 10,
  hugeRedeemPolicy: 'PRORATA',
  quickRedeemEnabled: 0,
  quickRedeemDailyLimitYuan: undefined as number | undefined,
  quickRedeemAdvanceMaxYuan: undefined as number | undefined,
  quickRedeemAdvanceBalanceYuan: undefined as number | undefined,
})
const purchaseTiers = ref<Array<{ minYuan: number; maxYuan?: number; feeRatePct: number; remark: string }>>([])
const redeemTiers = ref<Array<{ minDays: number; maxDays?: number; feeRatePct: number; isPunitive: boolean; remark: string }>>([])

async function openRulesDialog(row: ProductRow) {
  Object.assign(rulesForm, {
    productId: row.id,
    productName: row.shortName || row.name,
    forbidMismatch: row.forbidMismatch ?? 1,
    coolingPeriodHours: row.coolingPeriodHours ?? 0,
    minPurchaseYuan: Number(row.minPurchaseAmount ?? 10000) / 100,
    minAddPurchaseYuan: Number(row.minAddPurchaseAmount ?? 10000) / 100,
    maxSinglePurchaseYuan: row.maxSinglePurchaseAmount ? Number(row.maxSinglePurchaseAmount) / 100 : undefined,
    dailyPurchaseLimitYuan: row.dailyPurchaseLimit ? Number(row.dailyPurchaseLimit) / 100 : undefined,
    maxHoldingYuan: row.maxHoldingAmount ? Number(row.maxHoldingAmount) / 100 : undefined,
    minRedeemShares: Number(row.minRedeemShares ?? 1),
    minHoldingShares: Number(row.minHoldingShares ?? 0),
    minEstablishYuan: row.minEstablishAmount ? Number(row.minEstablishAmount) / 100 : undefined,
    minEstablishHolders: row.minEstablishHolders ?? undefined,
    hugeRedeemEnabled: row.hugeRedeemEnabled ?? 0,
    hugeRedeemThresholdPct: Number(row.hugeRedeemThreshold ?? 0.1) * 100,
    hugeRedeemPolicy: row.hugeRedeemPolicy || 'PRORATA',
    quickRedeemEnabled: row.quickRedeemEnabled ?? 0,
    quickRedeemDailyLimitYuan: row.quickRedeemDailyLimit ? Number(row.quickRedeemDailyLimit) / 100 : undefined,
    quickRedeemAdvanceMaxYuan: row.quickRedeemAdvanceMax ? Number(row.quickRedeemAdvanceMax) / 100 : undefined,
    quickRedeemAdvanceBalanceYuan: row.quickRedeemAdvanceBalance ? Number(row.quickRedeemAdvanceBalance) / 100 : undefined,
  })
  const tiers = await getFeeTiers(row.id)
  purchaseTiers.value = tiers
    .filter((t) => t.bizType === 0)
    .map((t) => ({
      minYuan: Number(t.thresholdMin) / 100,
      maxYuan: t.thresholdMax != null ? Number(t.thresholdMax) / 100 : undefined,
      feeRatePct: Number((Number(t.feeRate) * 100).toFixed(2)),
      remark: t.remark || '',
    }))
  redeemTiers.value = tiers
    .filter((t) => t.bizType === 1)
    .map((t) => ({
      minDays: Number(t.thresholdMin),
      maxDays: t.thresholdMax != null ? Number(t.thresholdMax) : undefined,
      feeRatePct: Number((Number(t.feeRate) * 100).toFixed(2)),
      isPunitive: t.isPunitive === 1,
      remark: t.remark || '',
    }))
  rulesDialogVisible.value = true
}

function addPurchaseTier() {
  purchaseTiers.value.push({ minYuan: 0, maxYuan: undefined, feeRatePct: 1.0, remark: '' })
}

function addRedeemTier() {
  redeemTiers.value.push({ minDays: 0, maxDays: undefined, feeRatePct: 0.5, isPunitive: false, remark: '' })
}

async function saveRules() {
  rulesSaving.value = true
  try {
    const feeTiers: ProductFeeTier[] = [
      ...purchaseTiers.value.map((t) => ({
        bizType: 0,
        thresholdMin: yuanToFen(t.minYuan || 0),
        thresholdMax: t.maxYuan != null && t.maxYuan > 0 ? yuanToFen(t.maxYuan) : null,
        feeRate: (Number(t.feeRatePct || 0) / 100).toFixed(4),
        isPunitive: 0,
        remark: t.remark,
      })),
      ...redeemTiers.value.map((t) => ({
        bizType: 1,
        thresholdMin: Math.round(t.minDays || 0),
        thresholdMax: t.maxDays != null && t.maxDays > 0 ? Math.round(t.maxDays) : null,
        feeRate: (Number(t.feeRatePct || 0) / 100).toFixed(4),
        isPunitive: t.isPunitive ? 1 : 0,
        remark: t.remark,
      })),
    ]
    await saveProductRules({
      productId: rulesForm.productId,
      forbidMismatch: rulesForm.forbidMismatch,
      coolingPeriodHours: rulesForm.coolingPeriodHours || 0,
      minPurchaseAmount: yuanToFen(rulesForm.minPurchaseYuan || 0),
      minAddPurchaseAmount: yuanToFen(rulesForm.minAddPurchaseYuan || 0),
      maxSinglePurchaseAmount: rulesForm.maxSinglePurchaseYuan ? yuanToFen(rulesForm.maxSinglePurchaseYuan) : null,
      dailyPurchaseLimit: rulesForm.dailyPurchaseLimitYuan ? yuanToFen(rulesForm.dailyPurchaseLimitYuan) : null,
      maxHoldingAmount: rulesForm.maxHoldingYuan ? yuanToFen(rulesForm.maxHoldingYuan) : null,
      minRedeemShares: Number(rulesForm.minRedeemShares || 0),
      minHoldingShares: Number(rulesForm.minHoldingShares || 0),
      minEstablishAmount: rulesForm.minEstablishYuan ? yuanToFen(rulesForm.minEstablishYuan) : null,
      minEstablishHolders: rulesForm.minEstablishHolders ?? null,
      hugeRedeemEnabled: rulesForm.hugeRedeemEnabled,
      hugeRedeemThreshold: Number((Number(rulesForm.hugeRedeemThresholdPct || 10) / 100).toFixed(4)),
      hugeRedeemPolicy: rulesForm.hugeRedeemPolicy,
      quickRedeemEnabled: rulesForm.quickRedeemEnabled,
      quickRedeemDailyLimit: rulesForm.quickRedeemDailyLimitYuan ? yuanToFen(rulesForm.quickRedeemDailyLimitYuan) : null,
      quickRedeemAdvanceMax: rulesForm.quickRedeemAdvanceMaxYuan ? yuanToFen(rulesForm.quickRedeemAdvanceMaxYuan) : null,
      quickRedeemAdvanceBalance: rulesForm.quickRedeemAdvanceBalanceYuan != null ? yuanToFen(rulesForm.quickRedeemAdvanceBalanceYuan) : null,
      feeTiers,
    })
    ElMessage.success('产品交易规则与费率已保存')
    rulesDialogVisible.value = false
    await load()
  } finally {
    rulesSaving.value = false
  }
}

/* ---------- 净值同步（多渠道行情数据源适配层） ---------- */
const syncLoading = ref(false)
const channelDialogVisible = ref(false)
const channelSaving = ref(false)
const navChannelItems = ref<NavChannelItem[]>([])
const channelForm = reactive({
  provider: 'composite',
  channels: ['eastmoney', 'danjuan', 'sina'] as string[],
  fallbackToMock: true,
  valuationFileEnabled: false,
  valuationFileLocation: '',
})

async function onSyncNav(channel?: string) {
  syncLoading.value = true
  try {
    const r = await syncNav(undefined, channel)
    const hits = r.channelHits
      ? Object.entries(r.channelHits)
          .map(([k, v]) => `${k}:${v}`)
          .join(', ')
      : r.source
    if (r.synced > 0) {
      ElMessage.success(`净值同步完成（${hits}）：更新 ${r.synced} 条，跳过 ${r.skipped} 条`)
    } else {
      ElMessage.info(`净值已最新（${hits}）：${r.skipped} 只产品无新数据`)
    }
    await load()
  } finally {
    syncLoading.value = false
  }
}

async function openChannelDialog() {
  const overview = await getNavChannels()
  channelForm.provider = overview.provider || 'composite'
  channelForm.channels = overview.channels || ['eastmoney', 'danjuan', 'sina']
  channelForm.fallbackToMock = Boolean(overview.fallbackToMock)
  channelForm.valuationFileEnabled = Boolean(overview.valuationFileEnabled)
  channelForm.valuationFileLocation = overview.valuationFileLocation || ''
  navChannelItems.value = overview.items || []
  channelDialogVisible.value = true
}

async function saveChannelConfig() {
  channelSaving.value = true
  try {
    const overview = await updateNavChannelConfig({
      provider: channelForm.provider,
      channels: channelForm.channels,
      fallbackToMock: channelForm.fallbackToMock,
      valuationFileEnabled: channelForm.valuationFileEnabled,
      valuationFileLocation: channelForm.valuationFileLocation,
    })
    navChannelItems.value = overview.items || []
    ElMessage.success('净值行情渠道配置已更新')
  } finally {
    channelSaving.value = false
  }
}

onMounted(() => {
  if (route.query.keyword) {
    query.keyword = route.query.keyword as string
  }
  load()
})
</script>

<template>
  <div>
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="产品名称 / 代码"
        clearable
        style="width: 240px"
        @keyup.enter="load"
      />
      <el-select v-model="query.type" placeholder="产品类型" clearable style="width: 130px">
        <el-option v-for="(label, i) in TYPE_LABELS" :key="i" :label="label" :value="i" />
      </el-select>
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 120px">
        <el-option v-for="(label, i) in STATUS_LABELS" :key="i" :label="label" :value="i" />
      </el-select>
      <el-button type="primary" @click="load">查询</el-button>
      <el-button
        v-if="userStore.hasPerm('product:nav')"
        type="success"
        plain
        :loading="syncLoading"
        @click="onSyncNav()"
      >
        同步净值
      </el-button>
      <el-button
        v-if="userStore.hasPerm('product:query')"
        plain
        @click="openChannelDialog"
      >
        行情源配置
      </el-button>
      <el-button v-if="userStore.hasPerm('product:save')" type="primary" plain @click="openCreate">
        新增产品
      </el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe @row-click="openDetail">
        <el-table-column prop="productCode" label="代码" width="76" />
        <el-table-column label="产品名称" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="prod-name">{{ row.shortName || row.name }}</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="76">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ TYPE_LABELS[row.type] }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="单位净值" width="88" align="right">
          <template #default="{ row }">
            <span class="num">{{ Number(row.nav).toFixed(4) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="日涨跌" width="86" align="right">
          <template #default="{ row }">
            <span
              class="num"
              :class="Number(row.navChangePct) > 0 ? 'up' : Number(row.navChangePct) < 0 ? 'down' : ''"
              :style="Number(row.navChangePct) === 0 ? 'color: var(--text-3)' : ''"
            >
              <el-icon v-if="Number(row.navChangePct) > 0" :size="11"><ArrowUp /></el-icon>
              <el-icon v-else-if="Number(row.navChangePct) < 0" :size="11"><ArrowDown /></el-icon>
              {{ Number(row.navChangePct).toFixed(2) }}%
            </span>
          </template>
        </el-table-column>
        <el-table-column label="规模（元）" width="128" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney(row.scale) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="navDate" label="净值日期" width="98" />
        <el-table-column label="状态" width="82">
          <template #default="{ row }">
            <span class="status-pill" :class="STATUS_CLASS[row.status]">
              <span class="dot" />{{ STATUS_LABELS[row.status] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="265" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('product:nav')"
              link
              type="primary"
              @click.stop="openNavDialog(row as ProductRow)"
            >
              录净值
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:nav:correct')"
              link
              type="warning"
              @click.stop="openCorrectDialog(row as ProductRow)"
            >
              净值更正
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:save')"
              link
              type="primary"
              @click.stop="openRulesDialog(row as ProductRow)"
            >
              规则费率
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:save')"
              link
              type="primary"
              @click.stop="openEdit(row as ProductRow)"
            >
              编辑
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:lifecycle') && (row as ProductRow).status === 3"
              link
              type="success"
              @click.stop="onEstablishIpo(row as ProductRow)"
            >
              募集成立
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:lifecycle') && (row as ProductRow).status === 3"
              link
              type="danger"
              @click.stop="openRaiseDialog(row as ProductRow)"
            >
              募集进度/退款
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:lifecycle') && [0, 1, 4].includes((row as ProductRow).status)"
              link
              type="danger"
              @click.stop="onInitiateLiquidation(row as ProductRow)"
            >
              发起清盘
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:lifecycle') && (row as ProductRow).status === 2"
              link
              type="warning"
              @click.stop="openLiquidationDialog(row as ProductRow)"
            >
              清盘结算复核
            </el-button>
            <el-button
              v-if="userStore.hasPerm('product:save') && ![2, 3, 5, 6].includes((row as ProductRow).status)"
              link
              :type="(row as ProductRow).status === 0 ? 'warning' : 'success'"
              @click.stop="togglePurchase(row as ProductRow)"
            >
              {{ (row as ProductRow).status === 4 ? '解除封闭' : (row as ProductRow).status === 0 ? '暂停申购' : '恢复申购' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next, sizes"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawerVisible" title="产品详情" size="520px">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <div class="detail-name">{{ detail.name }}</div>
          <div class="detail-sub">
            {{ detail.productCode }} · {{ TYPE_LABELS[detail.type] }} · {{ detail.riskLevel }} ·
            <span class="status-pill" :class="STATUS_CLASS[detail.status]">
              <span class="dot" />{{ STATUS_LABELS[detail.status] }}
            </span>
          </div>

          <div class="nav-hero">
            <div>
              <div class="nav-hero-label">单位净值（{{ detail.navDate }}）</div>
              <div class="nav-hero-value num">{{ Number(detail.nav).toFixed(4) }}</div>
            </div>
            <div>
              <div class="nav-hero-label">日涨跌</div>
              <div class="nav-hero-value num" :class="Number(detail.navChangePct) >= 0 ? 'up' : 'down'">
                {{ Number(detail.navChangePct ?? 0).toFixed(2) }}%
              </div>
            </div>
          </div>

          <div class="section-title">净值走势</div>
          <div id="nav-chart" style="width: 100%; height: 220px" />

          <div class="section-title">费率</div>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="份额类别">{{ detail.shareClass || 'A' }} 类</el-descriptions-item>
            <el-descriptions-item label="申购费率">{{ (Number(detail.feePurchase) * 100).toFixed(2) }}%</el-descriptions-item>
            <el-descriptions-item label="赎回费率">{{ (Number(detail.feeRedeem) * 100).toFixed(2) }}%</el-descriptions-item>
            <el-descriptions-item label="管理费率">{{ (Number(detail.feeManagement) * 100).toFixed(2) }}%</el-descriptions-item>
            <el-descriptions-item label="托管费率">{{ (Number(detail.feeCustodian ?? 0.002) * 100).toFixed(2) }}%</el-descriptions-item>
            <el-descriptions-item label="销售服务费率">{{ (Number(detail.feeSalesService ?? 0) * 100).toFixed(2) }}%</el-descriptions-item>
          </el-descriptions>

          <div class="section-title">交易限额与适当性规则</div>
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="适当性控制">
              {{ detail.forbidMismatch === 0 ? '需风险确认放行' : '严格拦截高风险申购' }}
            </el-descriptions-item>
            <el-descriptions-item label="首次/追加起点">
              ¥{{ fmtMoney(detail.minPurchaseAmount ?? 10000) }} / ¥{{ fmtMoney(detail.minAddPurchaseAmount ?? 10000) }}
            </el-descriptions-item>
            <el-descriptions-item label="单笔/单日上限">
              {{ detail.maxSinglePurchaseAmount ? '¥' + fmtMoney(detail.maxSinglePurchaseAmount) : '不限' }} /
              {{ detail.dailyPurchaseLimit ? '¥' + fmtMoney(detail.dailyPurchaseLimit) : '不限' }}
            </el-descriptions-item>
            <el-descriptions-item label="持有上限">
              {{ detail.maxHoldingAmount ? '¥' + fmtMoney(detail.maxHoldingAmount) : '不限' }}
            </el-descriptions-item>
            <el-descriptions-item label="最低赎回份额">{{ Number(detail.minRedeemShares ?? 1).toFixed(2) }} 份</el-descriptions-item>
            <el-descriptions-item label="最低保留份额">{{ Number(detail.minHoldingShares ?? 0).toFixed(2) }} 份</el-descriptions-item>
            <el-descriptions-item label="越级冷静期">{{ detail.coolingPeriodHours ? `${detail.coolingPeriodHours} 小时` : '无' }}</el-descriptions-item>
            <el-descriptions-item label="巨额赎回控制">
              {{ detail.hugeRedeemEnabled === 1 ? `已启用 (≥${(Number(detail.hugeRedeemThreshold || 0.1) * 100).toFixed(1)}% · ${detail.hugeRedeemPolicy || 'PRORATA'})` : '未启用' }}
            </el-descriptions-item>
            <el-descriptions-item v-if="detail.type === 3 || detail.quickRedeemEnabled === 1" label="货币收益/快赎额度" :span="2">
              <span v-if="detail.type === 3">万份 ¥{{ Number(detail.profit10k || 0).toFixed(4) }} · 7日年化 {{ Number(detail.annualized7d || 0).toFixed(2) }}% · </span>
              {{ detail.quickRedeemEnabled === 1 ? `T+0垫资池可用 ¥${fmtMoney(detail.quickRedeemAdvanceBalance ?? 0)} / 日限 ¥${fmtMoney(detail.quickRedeemDailyLimit ?? 0)}` : '未启用快赎' }}
            </el-descriptions-item>
          </el-descriptions>

          <div v-if="detail.feeTiers?.length" class="section-title">阶梯与惩罚性费率规则</div>
          <el-table v-if="detail.feeTiers?.length" :data="detail.feeTiers" size="small" border>
            <el-table-column label="类型" width="76">
              <template #default="{ row }">{{ row.bizType === 0 ? '申购金额' : '赎回持有' }}</template>
            </el-table-column>
            <el-table-column label="区间" width="138">
              <template #default="{ row }">
                <template v-if="row.bizType === 0">
                  {{ fenToYuan(row.thresholdMin) }} ~ {{ row.thresholdMax ? fenToYuan(row.thresholdMax) : '以上' }}
                </template>
                <template v-else>
                  {{ row.thresholdMin }} ~ {{ row.thresholdMax != null ? row.thresholdMax + '天' : '以上' }}
                </template>
              </template>
            </el-table-column>
            <el-table-column label="费率" width="84" align="right">
              <template #default="{ row }">
                <span class="num" :style="row.isPunitive === 1 ? 'color:#dc2626;font-weight:600' : ''">
                  {{ (Number(row.feeRate) * 100).toFixed(2) }}%
                </span>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="说明" min-width="110" show-overflow-tooltip />
          </el-table>

          <div class="section-title">基本信息</div>
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="基金经理">{{ detail.manager || '—' }}</el-descriptions-item>
            <el-descriptions-item label="托管人">{{ detail.custodian || '—' }}</el-descriptions-item>
            <el-descriptions-item label="成立日期">{{ detail.estDate || '—' }}</el-descriptions-item>
            <el-descriptions-item label="规模">{{ fmtMoney(detail.scale) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.minEstablishAmount" label="最低成立规模">{{ fmtMoney(detail.minEstablishAmount) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.minEstablishHolders" label="最低成立户数">{{ detail.minEstablishHolders }} 户</el-descriptions-item>
            <el-descriptions-item v-if="detail.raiseFailReason" label="募集失败原因" :span="2">{{ detail.raiseFailReason }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.liquidateDate" label="清盘基准日">{{ detail.liquidateDate }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.liquidateReason" label="清盘原因">{{ detail.liquidateReason }}</el-descriptions-item>
          </el-descriptions>

          <div class="section-title">银行账户（资金清算收付）</div>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="募集账户">
              {{ detail.raiseBankName || '—' }}
              <span v-if="detail.raiseBankNo" class="bank-no">联行号 {{ detail.raiseBankNo }}</span>
              <span v-if="detail.raiseBankAccountNo" class="bank-no">
                {{ detail.raiseBankAccountNo }}（{{ detail.raiseBankAccountName || '—' }}）
              </span>
            </el-descriptions-item>
            <el-descriptions-item label="产品专户">
              {{ detail.productBankName || '—' }}
              <span v-if="detail.productBankNo" class="bank-no">联行号 {{ detail.productBankNo }}</span>
              <span v-if="detail.productBankAccountNo" class="bank-no">
                {{ detail.productBankAccountNo }}（{{ detail.productBankAccountName || '—' }}）
              </span>
            </el-descriptions-item>
          </el-descriptions>

          <div class="section-title">分红历史（{{ dividendPlans.length }}）</div>
          <el-table v-if="dividendPlans.length" :data="dividendPlans" size="small" border>
            <el-table-column prop="planNo" label="方案编号" width="130" />
            <el-table-column label="方式" width="90">
              <template #default="{ row }">
                <span class="biz-tag" :class="row.method === 0 ? 'purchase' : 'reinvest'">
                  {{ row.method === 0 ? '现金分红' : '红利再投' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="每份额分红" width="95" align="right">
              <template #default="{ row }">
                <span class="num">{{ Number(row.dividendPerUnit).toFixed(4) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="分红总额" width="110" align="right">
              <template #default="{ row }">
                <span class="num">{{ row.totalAmount ? fenToYuan(row.totalAmount) : '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                {{ { DRAFT: '预案', ANNOUNCED: '已公告', GENERATED: '明细已生成', PAID: '已发放' }[row.status as string] }}
              </template>
            </el-table-column>
            <el-table-column prop="payDate" label="发放日" width="95" />
          </el-table>
          <el-empty v-else description="暂无分红记录" :image-size="48" />
        </template>
      </div>
    </el-drawer>

    <!-- 新增 / 编辑 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="产品代码" prop="productCode">
          <el-input v-model="form.productCode" placeholder="6 位数字，如 910001" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="产品全称" prop="name">
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="产品简称">
          <el-input v-model="form.shortName" />
        </el-form-item>
        <el-form-item label="产品类型">
          <el-select v-model="form.type" style="width: 180px">
            <el-option v-for="(label, i) in TYPE_LABELS" :key="i" :label="label" :value="i" />
          </el-select>
        </el-form-item>
        <el-form-item label="产品状态">
          <el-select v-model="form.status" style="width: 180px">
            <el-option :value="0" label="正常交易" />
            <el-option :value="1" label="暂停申购" />
            <el-option :value="3" label="募集中（IPO认购）" />
            <el-option :value="4" label="封闭期（限申赎）" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.status === 3 || form.raiseStartDate" label="募集起止日">
          <el-date-picker v-model="form.raiseStartDate" type="date" value-format="YYYY-MM-DD" placeholder="募集开始" style="width: 155px" />
          <span style="margin: 0 6px">-</span>
          <el-date-picker v-model="form.raiseEndDate" type="date" value-format="YYYY-MM-DD" placeholder="募集结束" style="width: 155px" />
        </el-form-item>
        <el-form-item v-if="form.status === 3 || form.status === 4 || form.closedEndDate" label="封闭截止日">
          <el-date-picker v-model="form.closedEndDate" type="date" value-format="YYYY-MM-DD" placeholder="封闭期截止日（可选）" style="width: 180px" />
        </el-form-item>
        <el-form-item label="风险等级">
          <el-select v-model="form.riskLevel" style="width: 120px">
            <el-option v-for="r in ['R1', 'R2', 'R3', 'R4', 'R5']" :key="r" :label="r" :value="r" />
          </el-select>
        </el-form-item>
        <el-form-item label="基金经理">
          <el-input v-model="form.manager" />
        </el-form-item>
        <el-form-item label="托管人">
          <el-input v-model="form.custodian" />
        </el-form-item>
        <el-form-item label="申购费率">
          <el-input-number v-model="feeForm.feePurchase" :precision="4" :step="0.001" :min="0" :max="0.2" style="width: 160px" />
        </el-form-item>
        <el-form-item label="赎回费率">
          <el-input-number v-model="feeForm.feeRedeem" :precision="4" :step="0.001" :min="0" :max="0.2" style="width: 160px" />
        </el-form-item>
        <el-form-item label="管理费率">
          <el-input-number v-model="feeForm.feeManagement" :precision="4" :step="0.001" :min="0" :max="0.1" style="width: 160px" />
        </el-form-item>
        <el-form-item label="托管费率">
          <el-input-number v-model="feeForm.feeCustodian" :precision="4" :step="0.0005" :min="0" :max="0.05" style="width: 160px" />
        </el-form-item>
        <el-form-item label="份额类别">
          <el-select v-model="form.shareClass" style="width: 120px">
            <el-option label="A 类" value="A" />
            <el-option label="B 类" value="B" />
            <el-option label="C 类" value="C" />
          </el-select>
        </el-form-item>
        <el-form-item label="销售服务费率">
          <el-input-number v-model="feeForm.feeSalesService" :precision="4" :step="0.0005" :min="0" :max="0.05" style="width: 160px" />
        </el-form-item>
        <el-form-item label="成立日期">
          <el-date-picker v-model="form.estDate" type="date" value-format="YYYY-MM-DD" style="width: 180px" />
        </el-form-item>
        <el-divider content-position="left">募集账户</el-divider>
        <el-form-item label="开户行">
          <BankSelect
            v-model:bank-no="form.raiseBankNo"
            v-model:bank-name="form.raiseBankName"
            head-placeholder="搜索总行，如：工商（缴款入金）"
          />
        </el-form-item>
        <el-form-item label="账号">
          <el-input v-model="form.raiseBankAccountNo" maxlength="40" placeholder="客户缴款入金的募集户账号" />
        </el-form-item>
        <el-form-item label="户名">
          <el-input v-model="form.raiseBankAccountName" maxlength="100" placeholder="如：汇盈成长精选募集专户" />
        </el-form-item>
        <el-divider content-position="left">产品专户</el-divider>
        <el-form-item label="开户行">
          <BankSelect
            v-model:bank-no="form.productBankNo"
            v-model:bank-name="form.productBankName"
            head-placeholder="搜索总行，如：建设（返款出金）"
          />
        </el-form-item>
        <el-form-item label="账号">
          <el-input v-model="form.productBankAccountNo" maxlength="40" placeholder="返款划出的产品专户账号（流水匹配键）" />
        </el-form-item>
        <el-form-item label="户名">
          <el-input v-model="form.productBankAccountName" maxlength="100" placeholder="如：汇盈成长精选产品专户" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <!-- 多渠道净值行情源配置与状态 -->
    <el-dialog v-model="channelDialogVisible" title="净值行情数据源配置（多渠道主备与估值表接入）" width="760px">
      <el-form label-width="126px" size="small">
        <el-form-item label="路由模式">
          <el-select v-model="channelForm.provider" style="width: 240px">
            <el-option value="composite" label="多渠道按序自动主备切换" />
            <el-option value="eastmoney" label="东方财富（天天基金）" />
            <el-option value="danjuan" label="蛋卷基金" />
            <el-option value="sina" label="新浪财经 OpenAPI" />
            <el-option value="valuation-file" label="外部托管行估值表" />
            <el-option value="mock" label="本地随机模拟源" />
          </el-select>
        </el-form-item>
        <el-form-item label="主备渠道顺序">
          <el-select v-model="channelForm.channels" multiple style="width: 460px">
            <el-option value="eastmoney" label="东方财富（天天基金）" />
            <el-option value="danjuan" label="蛋卷基金" />
            <el-option value="sina" label="新浪财经" />
            <el-option value="valuation-file" label="托管行估值表" />
          </el-select>
        </el-form-item>
        <el-form-item label="演示代码兜底">
          <el-switch v-model="channelForm.fallbackToMock" active-text="公募无记录(如9xxxxx)回退模拟源" inactive-text="严格禁用模拟源" />
        </el-form-item>
        <el-form-item label="托管行估值表文件">
          <el-switch v-model="channelForm.valuationFileEnabled" style="margin-right: 10px" />
          <el-input v-model="channelForm.valuationFileLocation" placeholder="本地目录/文件路径或托管行估值表接口 URL" style="width: 420px" />
        </el-form-item>
      </el-form>
      <el-table :data="navChannelItems" size="small" border style="margin-top: 8px">
        <el-table-column prop="code" label="渠道标识" width="115" />
        <el-table-column prop="displayName" label="渠道说明" min-width="200" show-overflow-tooltip />
        <el-table-column label="启用" width="70" align="center">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" size="small">{{ row.enabled ? '启用' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="endpoint" label="数据源地址" min-width="190" show-overflow-tooltip />
        <el-table-column label="健康" width="76" align="center">
          <template #default="{ row }">
            <el-tag :type="row.lastStatus === 'ERROR' || row.lastStatus === 'FAILED' ? 'danger' : row.lastStatus === 'OK' || row.lastStatus === 'SUCCESS' ? 'success' : 'info'" size="small">
              {{ ({ IDLE: '待命', OK: '正常', SUCCESS: '正常', ERROR: '异常', FAILED: '异常' } as Record<string, string>)[row.lastStatus] || row.lastStatus || '待命' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="单通道实测" width="95" align="center">
          <template #default="{ row }">
            <el-button link type="primary" :loading="syncLoading" @click="onSyncNav(row.code)">触发同步</el-button>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="channelDialogVisible = false">关闭</el-button>
        <el-button v-if="userStore.hasPerm('product:save')" type="primary" :loading="channelSaving" @click="saveChannelConfig">
          保存配置
        </el-button>
      </template>
    </el-dialog>

    <!-- 录入净值 -->
    <el-dialog v-model="navDialogVisible" :title="`录入净值 · ${navForm.productName}`" width="420px">
      <el-form label-width="90px">
        <el-form-item label="净值日期">
          <el-date-picker v-model="navForm.navDate" type="date" value-format="YYYY-MM-DD" style="width: 220px" />
          <div class="nav-acc-tip">仅支持 A 股开市交易日（不可晚于今日）</div>
        </el-form-item>
        <el-form-item label="单位净值">
          <el-input-number v-model="navForm.nav" :precision="4" :step="0.0001" :min="0.0001" style="width: 220px" />
        </el-form-item>
        <el-form-item label="累计净值">
          <el-input-number v-model="navForm.navAcc" :precision="4" :step="0.0001" :min="0.0001" style="width: 220px" />
          <div class="nav-acc-tip">不填则默认等于单位净值</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="navDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="navSaving" @click="saveNav">提交</el-button>
      </template>
    </el-dialog>

    <!-- 正式净值更正申请（双人复核试算与提交） -->
    <el-dialog v-model="correctDialogVisible" :title="`正式净值更正申请 · ${correctForm.productName}`" width="660px">
      <el-form label-width="110px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="净值归属日期">
              <el-date-picker v-model="correctForm.navDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="更正后单位净值">
              <el-input-number v-model="correctForm.newNav" :precision="4" :step="0.0001" :min="0.0001" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="更正后累计净值">
              <el-input-number v-model="correctForm.newNavAcc" :precision="4" :step="0.0001" :min="0.0001" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12" style="display: flex; align-items: flex-end; justify-content: flex-end; padding-bottom: 18px">
            <el-button :loading="correctPreviewLoading" @click="onPreviewCorrection">影响范围试算预览</el-button>
            <el-button link type="info" @click="openCorrectionLogs(correctForm.productId)">历史更正台账</el-button>
          </el-col>
        </el-row>
        <el-form-item label="更正原因" required>
          <el-input v-model="correctForm.reason" type="textarea" :rows="2" placeholder="必填，例如：托管行估值复核发现估值日期权计提偏差" />
        </el-form-item>
      </el-form>

      <div v-if="correctPreview" style="margin-top: 8px; padding: 10px; background: var(--surface-2); border-radius: 6px; border: 1px solid var(--border)">
        <div style="font-size: 13px; margin-bottom: 8px">
          原正式净值 <strong>{{ Number(correctPreview.oldNav).toFixed(4) }}</strong> (v{{ correctPreview.oldVersion }})
          → 拟更正 <strong>{{ Number(correctPreview.newNav).toFixed(4) }}</strong>
          · 受影响有效确认单：<strong>{{ correctPreview.affectedOrderCount }} 笔</strong>
          · 份额净变动：<strong>{{ Number(correctPreview.totalShareDelta).toFixed(2) }} 份</strong>
          · 赎回/资金差额：<strong>{{ fenToYuan(Number(correctPreview.totalPayoutDeltaFen || 0)) }}</strong>
        </div>
        <el-table v-if="correctPreview.items?.length" :data="correctPreview.items" size="small" max-height="200">
          <el-table-column prop="orderNo" label="订单号" width="145" />
          <el-table-column prop="customerName" label="客户" width="100" />
          <el-table-column label="原份额 → 新份额" width="160">
            <template #default="{ row }">{{ row.oldShares }} → {{ row.newShares }}</template>
          </el-table-column>
          <el-table-column prop="holdingShareDelta" label="份额净调差" width="100" align="right" />
          <el-table-column label="资金差额" align="right">
            <template #default="{ row }">{{ fenToYuan(Number(row.payoutDeltaFen || 0)) }}</template>
          </el-table-column>
        </el-table>
      </div>

      <template #footer>
        <el-button @click="correctDialogVisible = false">取消</el-button>
        <el-button type="warning" :loading="correctSubmitting" @click="onSubmitCorrection">提交双人复核</el-button>
      </template>
    </el-dialog>

    <!-- 正式净值更正台账 -->
    <el-dialog v-model="correctionLedgerVisible" title="正式净值更正与差额重算台账" width="820px">
      <el-table :data="correctionLogs" size="small" stripe>
        <el-table-column prop="correctionNo" label="更正流水号" width="145" />
        <el-table-column prop="navDate" label="净值日" width="105" />
        <el-table-column label="净值与版本变更" width="180">
          <template #default="{ row }">{{ row.oldNav }} (v{{ row.oldVersion }}) → {{ row.newNav }} (v{{ row.newVersion }})</template>
        </el-table-column>
        <el-table-column prop="affectedOrderCount" label="重算单数" width="85" align="center" />
        <el-table-column prop="totalShareDelta" label="份额变动" width="100" align="right" />
        <el-table-column label="资金差额" width="105" align="right">
          <template #default="{ row }">{{ fenToYuan(Number(row.totalPayoutDeltaFen || 0)) }}</template>
        </el-table-column>
        <el-table-column label="经办/复核" width="130">
          <template #default="{ row }">{{ row.makerUsername }} / {{ row.checkerUsername }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="140" show-overflow-tooltip />
      </el-table>
    </el-dialog>

    <!-- 交易规则与阶梯费率弹窗 -->
    <el-dialog v-model="rulesDialogVisible" :title="`交易规则与阶梯费率 · ${rulesForm.productName}`" width="760px">
      <el-form label-width="128px" size="small">
        <el-row :gutter="12">
          <el-col :span="24">
            <el-form-item label="适当性越级策略">
              <el-radio-group v-model="rulesForm.forbidMismatch">
                <el-radio :value="1">严格拦截（客户风险等级必须 ≥ 产品等级）</el-radio>
                <el-radio :value="0">风险告知后放行（R1保守型仍拦截）</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="首次最低申购(元)">
              <el-input-number v-model="rulesForm.minPurchaseYuan" :precision="2" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="追加最低申购(元)">
              <el-input-number v-model="rulesForm.minAddPurchaseYuan" :precision="2" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="单笔申购上限(元)">
              <el-input-number v-model="rulesForm.maxSinglePurchaseYuan" :precision="2" :min="0" placeholder="留空不限" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="单日累计上限(元)">
              <el-input-number v-model="rulesForm.dailyPurchaseLimitYuan" :precision="2" :min="0" placeholder="留空不限" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="客户持有上限(元)">
              <el-input-number v-model="rulesForm.maxHoldingYuan" :precision="2" :min="0" placeholder="留空不限" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="最低赎回份额(份)">
              <el-input-number v-model="rulesForm.minRedeemShares" :precision="2" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="最低保留份额(份)">
              <el-input-number v-model="rulesForm.minHoldingShares" :precision="2" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="越级冷静期(小时)">
              <el-input-number v-model="rulesForm.coolingPeriodHours" :precision="0" :min="0" :max="168" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="最低成立规模(元)">
              <el-input-number v-model="rulesForm.minEstablishYuan" :precision="2" :min="0" placeholder="留空不限" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="最低成立户数(户)">
              <el-input-number v-model="rulesForm.minEstablishHolders" :precision="0" :min="0" placeholder="留空不限" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-divider content-position="left">巨额赎回与 T+0 快赎额度配置</el-divider>
          </el-col>
          <el-col :span="8">
            <el-form-item label="启用巨额赎回控制">
              <el-switch v-model="rulesForm.hugeRedeemEnabled" :active-value="1" :inactive-value="0" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="触发比例(%)">
              <el-input-number v-model="rulesForm.hugeRedeemThresholdPct" :precision="1" :min="1" :max="50" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="默认处置策略">
              <el-select v-model="rulesForm.hugeRedeemPolicy" style="width: 100%">
                <el-option value="PRORATA" label="按比例确认" />
                <el-option value="DEFER" label="顺延下一日" />
                <el-option value="CANCEL" label="撤销超额" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="启用T+0快赎">
              <el-switch v-model="rulesForm.quickRedeemEnabled" :active-value="1" :inactive-value="0" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="单日快赎限额(元)">
              <el-input-number v-model="rulesForm.quickRedeemDailyLimitYuan" :precision="2" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="垫资可用余额(元)">
              <el-input-number v-model="rulesForm.quickRedeemAdvanceBalanceYuan" :precision="2" :min="0" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>

        <el-divider content-position="left">
          申购金额阶梯费率
          <el-button link type="primary" size="small" @click="addPurchaseTier">+ 新增档位</el-button>
        </el-divider>
        <el-table :data="purchaseTiers" size="small" border>
          <el-table-column label="下限(含,元)" width="130">
            <template #default="{ row }"><el-input-number v-model="row.minYuan" :min="0" :controls="false" style="width: 100%" /></template>
          </el-table-column>
          <el-table-column label="上限(不含,元)" width="130">
            <template #default="{ row }"><el-input-number v-model="row.maxYuan" :min="0" :controls="false" placeholder="不封顶" style="width: 100%" /></template>
          </el-table-column>
          <el-table-column label="费率(%)" width="100">
            <template #default="{ row }"><el-input-number v-model="row.feeRatePct" :precision="2" :min="0" :max="20" :controls="false" style="width: 100%" /></template>
          </el-table-column>
          <el-table-column label="说明" min-width="160">
            <template #default="{ row }"><el-input v-model="row.remark" placeholder="档位备注" /></template>
          </el-table-column>
          <el-table-column width="60" align="center">
            <template #default="{ $index }"><el-button link type="danger" @click="purchaseTiers.splice($index, 1)">删</el-button></template>
          </el-table-column>
        </el-table>

        <el-divider content-position="left">
          赎回持有期阶梯与惩罚性费率（按 FIFO 持有天数）
          <el-button link type="primary" size="small" @click="addRedeemTier">+ 新增档位</el-button>
        </el-divider>
        <el-table :data="redeemTiers" size="small" border>
          <el-table-column label="下限(含,天)" width="110">
            <template #default="{ row }"><el-input-number v-model="row.minDays" :min="0" :controls="false" style="width: 100%" /></template>
          </el-table-column>
          <el-table-column label="上限(不含,天)" width="110">
            <template #default="{ row }"><el-input-number v-model="row.maxDays" :min="0" :controls="false" placeholder="不封顶" style="width: 100%" /></template>
          </el-table-column>
          <el-table-column label="费率(%)" width="95">
            <template #default="{ row }"><el-input-number v-model="row.feeRatePct" :precision="2" :min="0" :max="20" :controls="false" style="width: 100%" /></template>
          </el-table-column>
          <el-table-column label="惩罚性" width="76" align="center">
            <template #default="{ row }"><el-checkbox v-model="row.isPunitive" /></template>
          </el-table-column>
          <el-table-column label="说明" min-width="150">
            <template #default="{ row }"><el-input v-model="row.remark" placeholder="如：持有<7天惩罚性1.50%" /></template>
          </el-table-column>
          <el-table-column width="60" align="center">
            <template #default="{ $index }"><el-button link type="danger" @click="redeemTiers.splice($index, 1)">删</el-button></template>
          </el-table-column>
        </el-table>
      </el-form>
      <template #footer>
        <el-button @click="rulesDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="rulesSaving" @click="saveRules">保存规则</el-button>
      </template>
    </el-dialog>

    <!-- 募集进度核查与失败自动退款 -->
    <el-dialog v-model="raiseDialogVisible" title="基金募集进度与失败退款处置" width="560px">
      <div v-loading="raiseLoading">
        <el-descriptions v-if="raiseSummary" :column="2" border size="small">
          <el-descriptions-item label="产品">{{ raiseSummary.productCode }} {{ raiseSummary.productName }}</el-descriptions-item>
          <el-descriptions-item label="募集起止">{{ raiseSummary.raiseStartDate || '—' }} ~ {{ raiseSummary.raiseEndDate || '—' }}</el-descriptions-item>
          <el-descriptions-item label="已缴款认购总额">{{ fenToYuan(raiseSummary.paidAmountFen) }}</el-descriptions-item>
          <el-descriptions-item label="最低成立规模">{{ raiseSummary.minEstablishAmount ? fenToYuan(raiseSummary.minEstablishAmount) : '不限' }}</el-descriptions-item>
          <el-descriptions-item label="有效认购户数">{{ raiseSummary.paidHolderCount }} 户（{{ raiseSummary.paidOrderCount }} 笔）</el-descriptions-item>
          <el-descriptions-item label="最低成立户数">{{ raiseSummary.minEstablishHolders ? `${raiseSummary.minEstablishHolders} 户` : '不限' }}</el-descriptions-item>
          <el-descriptions-item label="待缴款委托">{{ raiseSummary.submitOrderCount }} 笔</el-descriptions-item>
          <el-descriptions-item label="成立条件核验">
            <el-tag :type="raiseSummary.eligible ? 'success' : 'danger'" size="small">
              {{ raiseSummary.eligible ? '已达标（可成立）' : '未达标' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item v-if="raiseSummary.shortfallReason" label="差额说明" :span="2">
            {{ raiseSummary.shortfallReason }}
          </el-descriptions-item>
        </el-descriptions>
        <el-form label-width="100px" style="margin-top: 14px">
          <el-form-item label="退款基准日">
            <el-date-picker v-model="raiseFailForm.refundDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
          </el-form-item>
          <el-form-item label="失败原因">
            <el-input v-model="raiseFailForm.reason" type="textarea" :rows="2" />
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="raiseDialogVisible = false">关闭</el-button>
        <el-button type="danger" :loading="raiseFailing" @click="onFailIpoRefund">执行募集失败自动退款</el-button>
      </template>
    </el-dialog>

    <!-- 产品清盘结算试算与双人复核提交 -->
    <el-dialog v-model="liqDialogVisible" :title="`产品清盘结算复核 · ${liqForm.productName}`" width="660px">
      <el-form label-width="105px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="清盘基准日">
              <el-date-picker v-model="liqForm.liquidateDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="清盘适用净值">
              <el-input-number v-model="liqForm.liquidateNav" :precision="4" :step="0.0001" :min="0.0001" style="width: 140px" />
              <el-button style="margin-left: 8px" :loading="liqLoading" @click="refreshLiquidationPreview">试算</el-button>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="清盘原因" required>
          <el-input v-model="liqForm.reason" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>

      <div v-if="liqPreview" style="padding: 10px; background: var(--surface-2); border-radius: 6px; border: 1px solid var(--border)">
        <div style="font-size: 13px; margin-bottom: 8px">
          有效持有人：<strong>{{ liqPreview.holderCount }} 户</strong>
          · 待清盘总份额：<strong>{{ Number(liqPreview.totalShares).toFixed(2) }} 份</strong>
          · 预计返款总额：<strong>{{ fenToYuan(liqPreview.estimatedPayoutFen) }}</strong>
          · 在途阻塞订单：
          <el-tag :type="liqPreview.blockingOrderCount > 0 ? 'danger' : 'success'" size="small">
            {{ liqPreview.blockingOrderCount }} 笔
          </el-tag>
        </div>
        <div v-if="liqPreview.blockingOrderCount > 0" style="color: #dc2626; font-size: 12px; margin-bottom: 8px">
          存在尚未完结订单（{{ (liqPreview.blockingOrderNos || []).join(', ') }}），需先完成确认或撤单后才可提交清盘复核。
        </div>
        <el-table v-if="liqPreview.items?.length" :data="liqPreview.items" size="small" max-height="200">
          <el-table-column prop="customerName" label="客户名称" width="140" />
          <el-table-column prop="shares" label="持有份额" width="130" align="right" />
          <el-table-column prop="frozenShares" label="冻结份额" width="110" align="right" />
          <el-table-column label="预计清盘返款" align="right">
            <template #default="{ row }">{{ fenToYuan(row.estimatedPayoutFen) }}</template>
          </el-table-column>
        </el-table>
      </div>
      <template #footer>
        <el-button @click="liqDialogVisible = false">取消</el-button>
        <el-button
          type="warning"
          :disabled="!liqPreview || liqPreview.blockingOrderCount > 0"
          :loading="liqSubmitting"
          @click="onSubmitLiquidationApproval"
        >
          提交清盘双人复核
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.prod-name {
  font-weight: 600;
  color: var(--text-1);
}

.detail-name {
  font-size: 16px;
  font-weight: 600;
  line-height: 1.4;
}

.detail-sub {
  font-size: 12px;
  color: var(--text-3);
  margin-top: 4px;
  display: flex;
  align-items: center;
  gap: 6px;
}

.nav-hero {
  margin-top: 14px;
  display: flex;
  gap: 40px;
  padding: 14px 18px;
  border-radius: var(--radius);
  background: radial-gradient(120% 90% at 90% -20%, rgba(46, 107, 255, 0.25), transparent 55%),
    linear-gradient(135deg, var(--ink-900), var(--ink-800));
  color: #e6ecf5;
}

.nav-hero-label {
  font-size: 11.5px;
  color: rgba(230, 236, 245, 0.55);
}

.nav-hero-value {
  font-size: 22px;
  font-weight: 700;
  margin-top: 4px;
  color: #fff;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  margin: 18px 0 8px;
}

.nav-acc-tip {
  font-size: 11px;
  color: var(--text-3);
  width: 100%;
  margin-top: 2px;
}
</style>
