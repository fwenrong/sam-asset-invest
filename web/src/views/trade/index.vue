<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import {
  cancelOrder,
  cancelSwitch,
  confirmOrderCallback,
  createOrder,
  createSwitch,
  getOrderDetail,
  getOrderPage,
  getSwitchPage,
  previewOrder,
  previewSwitch,
  type OrderPreviewResp,
  type OrderRow,
  type SwitchOrderRow,
  type SwitchPreviewResp,
} from '@/api/trade'
import { batchConfirm, confirmSwitch } from '@/api/ta'
import { getCustomerDetail, getCustomerPage, type CustomerRow, type FundAccount } from '@/api/customer'
import { getProductPage, type ProductRow } from '@/api/product'
import { getTradeDateInfo, type TradeDateInfo } from '@/api/system'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()
const route = useRoute()

/** 订单状态 chips（对齐原型：类型页签 + 状态筛选） */
const STATUS_CHIPS = [
  { key: '', label: '全部' },
  { key: 'SUBMIT', label: '待缴款/待确认' },
  { key: 'PAID', label: '已缴款' },
  { key: 'CONFIRMED', label: '已确认' },
  { key: 'REGISTERED', label: '已登记' },
  { key: 'COMPLETED', label: '已完成' },
  { key: 'CANCELLED', label: '已撤单' },
]

const STATUS_CLASS: Record<string, string> = {
  SUBMIT: 'info',
  PAID: 'info',
  CONFIRMED: 'ok',
  REGISTERED: 'ok',
  COMPLETED: 'ok',
  CANCELLED: 'frozen',
}

const ACTION_LABELS: Record<string, string> = {
  submit: '下单',
  pay_confirm: '缴款到账',
  share_confirm: '份额确认',
  register: '份额登记',
  payout_done: '返款完成',
  cancel: '撤单',
  QUICK_REDEEM: 'T+0快赎',
  CALLBACK_CONFIRM: '回访确认',
  HUGE_REDEEM: '巨额赎回处置',
}

const TYPE_LABELS = ['申购', '赎回']

const activeTab = ref<'order' | 'switch'>('order')

const loading = ref(false)
const rows = ref<OrderRow[]>([])
const total = ref(0)

const switchRows = ref<SwitchOrderRow[]>([])
const switchTotal = ref(0)
const switchQuery = reactive({
  pageNo: 1,
  pageSize: 10,
  status: '',
  keyword: '',
})
const SWITCH_STATUS_LABELS: Record<string, string> = {
  SUBMIT: '待确认',
  CONFIRMED: '已确认',
  CANCELLED: '已撤单',
}

const query = reactive({
  pageNo: 1,
  pageSize: 10,
  bizType: undefined as number | undefined,
  status: '',
  keyword: (route.query.keyword as string) || '',
})

/* ---------- 保存视图（localStorage） ---------- */
const STORAGE_KEY = 'sam_trade_views'
interface SavedView {
  name: string
  bizType?: number
  status: string
}
const savedViews = ref<SavedView[]>(JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]'))

function saveView() {
  if (query.bizType === undefined && !query.status) {
    ElMessage.warning('请先选择类型或状态筛选，再保存视图')
    return
  }
  ElMessageBox.prompt('给当前筛选起个名字', '保存视图', {
    inputValue: `视图${savedViews.value.length + 1}`,
    inputValidator: (v: string) => (v && v.trim().length > 0) || '名称不能为空',
  }).then(({ value }) => {
    savedViews.value.push({
      name: value.trim(),
      bizType: query.bizType,
      status: query.status,
    })
    localStorage.setItem(STORAGE_KEY, JSON.stringify(savedViews.value))
    ElMessage.success('视图已保存')
  })
}

function applyView(view: SavedView) {
  query.bizType = view.bizType
  query.status = view.status
  query.pageNo = 1
  load()
}

function removeView(index: number) {
  savedViews.value.splice(index, 1)
  localStorage.setItem(STORAGE_KEY, JSON.stringify(savedViews.value))
}

async function load() {
  loading.value = true
  try {
    if (activeTab.value === 'switch') {
      const data = await getSwitchPage({
        pageNo: switchQuery.pageNo,
        pageSize: switchQuery.pageSize,
        status: switchQuery.status || undefined,
        keyword: query.keyword || undefined,
      })
      switchRows.value = data.list
      switchTotal.value = Number(data.total)
    } else {
      const data = await getOrderPage({
        ...query,
        status: query.status || undefined,
      })
      rows.value = data.list
      total.value = Number(data.total)
    }
  } finally {
    loading.value = false
  }
}

function switchType(bizType: number | undefined) {
  activeTab.value = 'order'
  query.bizType = bizType
  query.pageNo = 1
  load()
}

function openSwitchTab() {
  activeTab.value = 'switch'
  switchQuery.pageNo = 1
  load()
}

function switchStatus(status: string) {
  if (activeTab.value === 'switch') {
    switchQuery.status = status
    switchQuery.pageNo = 1
  } else {
    query.status = status
    query.pageNo = 1
  }
  load()
}

/* ---------- 详情抽屉 ---------- */
const drawerVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<OrderRow | null>(null)

async function openDetail(row: OrderRow) {
  drawerVisible.value = true
  detailLoading.value = true
  try {
    detail.value = await getOrderDetail(row.id)
  } finally {
    detailLoading.value = false
  }
}

/* ---------- 新建交易 ---------- */
const dialogVisible = ref(false)
const saving = ref(false)
const formRef = ref()
const form = reactive({
  bizType: 0 as number,
  redeemMode: 0 as number, // 0 按金额 1 按份额 2 一键全额清仓 3 T+0快速赎回
  customerId: '' as string,
  productId: '' as string,
  fundAccountId: '' as string,
  amount: undefined as number | undefined,
  redeemShares: undefined as number | undefined,
  largeRedeemAction: 0 as number,
  remark: '',
  confirmRiskMismatch: false,
  /** 幂等键：对话框打开时生成，防网络重试/双击重复下单 */
  clientReqId: '',
})
const customerAccounts = ref<FundAccount[]>([])

const preview = ref<OrderPreviewResp | null>(null)
const previewLoading = ref(false)
let previewTimer: ReturnType<typeof setTimeout> | null = null

const hasInputForPreview = computed(() => {
  if (form.bizType === 0 || form.redeemMode === 0 || form.redeemMode === 3) return Boolean(form.amount && form.amount > 0)
  if (form.redeemMode === 1) return Boolean(form.redeemShares && form.redeemShares > 0)
  return true
})

async function runPreview() {
  if (!dialogVisible.value || !form.customerId || !form.productId) {
    preview.value = null
    return
  }
  const amountFen = form.amount && form.amount > 0 ? yuanToFen(form.amount) : undefined
  previewLoading.value = true
  try {
    preview.value = await previewOrder({
      bizType: form.bizType,
      redeemMode: form.bizType === 1 ? form.redeemMode : 0,
      customerId: form.customerId,
      productId: form.productId,
      fundAccountId: form.fundAccountId || undefined,
      amount: amountFen,
      redeemShares: form.bizType === 1 && form.redeemMode === 1 ? form.redeemShares : undefined,
      confirmRiskMismatch: form.confirmRiskMismatch,
      largeRedeemAction: form.bizType === 1 ? form.largeRedeemAction : undefined,
    })
  } catch {
    preview.value = null
  } finally {
    previewLoading.value = false
  }
}

watch(
  () => form.customerId,
  async (cId) => {
    form.fundAccountId = ''
    customerAccounts.value = []
    if (!dialogVisible.value || !cId) return
    try {
      const d = await getCustomerDetail(cId)
      customerAccounts.value = (d.fundAccounts || []).filter((a) => a.status === 0)
      if (customerAccounts.value.length > 0) {
        form.fundAccountId = customerAccounts.value[0].id
      }
    } catch {
      customerAccounts.value = []
    }
  },
)

watch(
  () =>
    [
      dialogVisible.value,
      form.bizType,
      form.redeemMode,
      form.customerId,
      form.productId,
      form.fundAccountId,
      form.amount,
      form.redeemShares,
      form.largeRedeemAction,
    ] as const,
  ([open, , , cId, pId]) => {
    form.confirmRiskMismatch = false
    if (previewTimer) clearTimeout(previewTimer)
    if (!open || !cId || !pId) {
      preview.value = null
      return
    }
    previewTimer = setTimeout(runPreview, 160)
  },
)

const customers = ref<CustomerRow[]>([])
const products = ref<ProductRow[]>([])
const customerLoading = ref(false)
const productLoading = ref(false)
const tradeDateInfo = ref<TradeDateInfo | null>(null)

const selectedCustomer = computed(() => customers.value.find((c) => c.id === form.customerId))
const selectedProduct = computed(() => products.value.find((p) => p.id === form.productId))
const customerFrozen = computed(() => selectedCustomer.value?.status === 1)
const productSuspended = computed(() => selectedProduct.value?.status === 1)

const rules = {
  customerId: [{ required: true, message: '请选择客户', trigger: 'change' }],
  productId: [{ required: true, message: '请选择产品', trigger: 'change' }],
}

async function openCreate() {
  form.bizType = 0
  form.redeemMode = 0
  form.customerId = ''
  form.productId = ''
  form.fundAccountId = ''
  customerAccounts.value = []
  form.amount = undefined
  form.redeemShares = undefined
  form.largeRedeemAction = 0
  form.remark = ''
  form.confirmRiskMismatch = false
  preview.value = null
  form.clientReqId = crypto.randomUUID()
  dialogVisible.value = true
  customerLoading.value = true
  productLoading.value = true
  try {
    const [c, p, cal] = await Promise.all([
      getCustomerPage({ pageNo: 1, pageSize: 200 }),
      getProductPage({ pageNo: 1, pageSize: 200 }),
      getTradeDateInfo().catch(() => null),
    ])
    customers.value = c.list
    products.value = p.list
    tradeDateInfo.value = cal
  } finally {
    customerLoading.value = false
    productLoading.value = false
  }
}

async function save() {
  if (formRef.value) {
    const valid = await formRef.value.validate().catch(() => false)
    if (!valid) return
  }
  if (customerFrozen.value) {
    ElMessage.warning('客户已冻结，禁止交易')
    return
  }
  if (form.bizType === 0 && productSuspended.value) {
    ElMessage.warning('该产品已暂停申购')
    return
  }
  if ((form.bizType === 0 || form.redeemMode === 0 || form.redeemMode === 3) && (!form.amount || form.amount <= 0)) {
    ElMessage.warning('请输入大于 0 的交易金额')
    return
  }
  if (form.bizType === 1 && form.redeemMode === 1 && (!form.redeemShares || form.redeemShares <= 0)) {
    ElMessage.warning('请输入大于 0 的赎回份额')
    return
  }
  if (preview.value && preview.value.riskCheckStatus === 'MISMATCH_CONFIRMABLE' && !form.confirmRiskMismatch) {
    ElMessage.warning('请先阅读并勾选适当性风险匹配确认声明')
    return
  }
  saving.value = true
  try {
    const created = await createOrder({
      bizType: form.bizType,
      redeemMode: form.bizType === 1 ? form.redeemMode : 0,
      customerId: form.customerId,
      productId: form.productId,
      fundAccountId: form.fundAccountId || undefined,
      amount: form.bizType === 0 || form.redeemMode === 0 || form.redeemMode === 3 ? yuanToFen(form.amount) : undefined,
      redeemShares: form.bizType === 1 && form.redeemMode === 1 ? form.redeemShares : undefined,
      largeRedeemAction: form.bizType === 1 ? form.largeRedeemAction : undefined,
      remark: form.remark || undefined,
      clientReqId: form.clientReqId || undefined,
      confirmRiskMismatch: form.confirmRiskMismatch || undefined,
    })
    ElMessage.success(
      form.bizType === 0
        ? created.orderKind === 1
          ? '募集期认购已提交并冻结资金，将于基金成立日统一折算份额'
          : '申购已提交并冻结账户资金，预计 T+1 确认'
        : form.redeemMode === 3
          ? 'T+0 快速赎回已完成垫资划付，资金已实时到账'
          : form.redeemMode === 2
            ? '全额清仓赎回已提交并冻结全部可用份额，预计 T+1 确认'
            : '赎回已提交并冻结在途份额，预计 T+1 确认',
    )
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

/* ---------- 基金转换弹窗与操作 ---------- */
const switchDialogVisible = ref(false)
const switchSaving = ref(false)
const switchPreview = ref<SwitchPreviewResp | null>(null)
const switchPreviewLoading = ref(false)
let switchPreviewTimer: ReturnType<typeof setTimeout> | null = null
const switchForm = reactive({
  customerId: '',
  fromProductId: '',
  toProductId: '',
  switchMode: 0, // 0 按份额 1 全额转出
  switchShares: undefined as number | undefined,
  confirmRiskMismatch: false,
  remark: '',
  clientReqId: '',
})

async function openCreateSwitch() {
  switchForm.customerId = ''
  switchForm.fromProductId = ''
  switchForm.toProductId = ''
  switchForm.switchMode = 0
  switchForm.switchShares = undefined
  switchForm.confirmRiskMismatch = false
  switchForm.remark = ''
  switchForm.clientReqId = crypto.randomUUID()
  switchPreview.value = null
  switchDialogVisible.value = true
  if (!customers.value.length || !products.value.length) {
    const [c, p] = await Promise.all([
      getCustomerPage({ pageNo: 1, pageSize: 200 }),
      getProductPage({ pageNo: 1, pageSize: 200 }),
    ])
    customers.value = c.list
    products.value = p.list
  }
}

watch(
  () =>
    [
      switchDialogVisible.value,
      switchForm.customerId,
      switchForm.fromProductId,
      switchForm.toProductId,
      switchForm.switchMode,
      switchForm.switchShares,
    ] as const,
  ([open, cId, fId, tId]) => {
    switchForm.confirmRiskMismatch = false
    if (switchPreviewTimer) clearTimeout(switchPreviewTimer)
    if (!open || !cId || !fId || !tId) {
      switchPreview.value = null
      return
    }
    switchPreviewTimer = setTimeout(async () => {
      switchPreviewLoading.value = true
      try {
        switchPreview.value = await previewSwitch({
          customerId: cId,
          fromProductId: fId,
          toProductId: tId,
          switchMode: switchForm.switchMode,
          switchShares: switchForm.switchMode === 0 ? switchForm.switchShares : undefined,
          confirmRiskMismatch: switchForm.confirmRiskMismatch,
        })
      } catch {
        switchPreview.value = null
      } finally {
        switchPreviewLoading.value = false
      }
    }, 160)
  },
)

const switchFormRef = ref()
const switchRules = {
  customerId: [{ required: true, message: '请选择客户', trigger: 'change' }],
  fromProductId: [{ required: true, message: '请选择转出产品', trigger: 'change' }],
  toProductId: [{ required: true, message: '请选择转入产品', trigger: 'change' }],
  switchShares: [{ required: true, message: '请输入转出份额', trigger: 'blur' }],
}

async function saveSwitch() {
  if (switchFormRef.value) {
    const valid = await switchFormRef.value.validate().catch(() => false)
    if (!valid) {
      ElMessage.warning('请完善基金转换必填信息')
      return
    }
  }
  if (!switchForm.customerId || !switchForm.fromProductId || !switchForm.toProductId) {
    ElMessage.warning('请选择客户、转出产品和转入产品')
    return
  }
  if (switchForm.switchMode === 0 && (!switchForm.switchShares || switchForm.switchShares <= 0)) {
    ElMessage.warning('请输入大于 0 的转出份额')
    return
  }
  if (
    switchPreview.value &&
    switchPreview.value.riskCheckStatus === 'MISMATCH_CONFIRMABLE' &&
    !switchForm.confirmRiskMismatch
  ) {
    ElMessage.warning('请先阅读并勾选转入产品适当性风险确认声明')
    return
  }
  switchSaving.value = true
  try {
    await createSwitch({
      customerId: switchForm.customerId,
      fromProductId: switchForm.fromProductId,
      toProductId: switchForm.toProductId,
      switchMode: switchForm.switchMode,
      switchShares: switchForm.switchMode === 0 ? switchForm.switchShares : undefined,
      confirmRiskMismatch: switchForm.confirmRiskMismatch || undefined,
      remark: switchForm.remark || undefined,
      clientReqId: switchForm.clientReqId || undefined,
    })
    ElMessage.success('基金转换已提交并冻结转出在途份额，预计 T+1 确认')
    switchDialogVisible.value = false
    activeTab.value = 'switch'
    await load()
  } finally {
    switchSaving.value = false
  }
}

async function onConfirmSwitch(row: SwitchOrderRow) {
  await ElMessageBox.confirm(
    `确认为转换单 ${row.switchNo}（${row.fromProductName} → ${row.toProductName} · ${Number(row.switchShares).toFixed(2)} 份）执行 TA 份额确认与双边台账登记？`,
    '基金转换 TA 确认',
    { type: 'warning' },
  )
  await confirmSwitch(row.id)
  ElMessage.success('基金转换已完成 TA 确认与双边持仓变更')
  await load()
}

async function onCancelSwitch(row: SwitchOrderRow) {
  const { value } = await ElMessageBox.prompt(
    `确认撤销基金转换单 ${row.switchNo} 并解冻转出份额？`,
    '转换撤单确认',
    { inputPlaceholder: '撤单原因（可留空）', type: 'warning' },
  )
  await cancelSwitch(row.id, value || undefined)
  ElMessage.success('转换单已撤单并释放冻结份额')
  await load()
}

/* ---------- 撤单与回访确认 ---------- */
async function onCallbackConfirm(row: OrderRow, pass: boolean) {
  const title = pass ? '适当性越级回访通过' : '回访拒绝并全额退款撤单'
  const { value } = await ElMessageBox.prompt(
    `${title}：订单 ${row.orderNo}（${row.customerName} · ¥${fenToYuan(row.amount)}）`,
    title,
    { inputPlaceholder: '回访记录/原因（可选）', type: pass ? 'info' : 'warning' },
  )
  await confirmOrderCallback(row.id, pass, value || undefined)
  ElMessage.success(pass ? '回访已通过，解除 TA 确认锁定' : '已拒绝并办理无损全额退款撤单')
  await load()
  if (detail.value && detail.value.id === row.id) {
    detail.value = await getOrderDetail(row.id)
  }
}

async function onCancel(row: OrderRow) {
  const { value } = await ElMessageBox.prompt(
    `确认撤销订单 ${row.orderNo}（${TYPE_LABELS[row.bizType]} · ${row.customerName} · ¥${fenToYuan(row.amount)}）？`,
    '撤单确认',
    { inputPlaceholder: '撤单原因（可留空）', type: 'warning' },
  )
  await cancelOrder(row.id, value || undefined)
  ElMessage.success('订单已撤单')
  await load()
}

/** 金额展示：后端存分，统一转元（千分位 + 2 位小数）；空值显示 — */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

/* ---------- 批量份额确认（调用 TA 批处理） ---------- */
const batchRunning = ref(false)
async function onBatchConfirm() {
  await ElMessageBox.confirm(
    '将扫描全部「已缴款」申购订单与「待确认」赎回订单，按最新净值完成份额确认与登记。确认执行？',
    '批量份额确认',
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

onMounted(load)
</script>

<template>
  <div>
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="订单号 / 客户 / 产品"
        clearable
        style="width: 220px"
        @keyup.enter="load"
      />
      <el-button type="primary" @click="load">查询</el-button>
      <div class="toolbar-spacer" />
      <el-button
        v-if="userStore.hasPerm('ta:confirm')"
        type="success"
        plain
        :loading="batchRunning"
        @click="onBatchConfirm"
      >
        批量份额确认
      </el-button>
      <el-button v-if="userStore.hasPerm('trade:save')" type="primary" plain @click="openCreateSwitch">
        基金转换
      </el-button>
      <el-button v-if="userStore.hasPerm('trade:save')" type="primary" @click="openCreate">
        新建交易
      </el-button>
    </div>

    <div class="card tabs-card">
      <div class="type-tabs">
        <button
          class="type-tab"
          :class="{ active: activeTab === 'order' && query.bizType === undefined }"
          @click="switchType(undefined)"
        >
          全部
        </button>
        <button
          class="type-tab purchase"
          :class="{ active: activeTab === 'order' && query.bizType === 0 }"
          @click="switchType(0)"
        >
          申购
        </button>
        <button
          class="type-tab redeem"
          :class="{ active: activeTab === 'order' && query.bizType === 1 }"
          @click="switchType(1)"
        >
          赎回
        </button>
        <button
          class="type-tab"
          :class="{ active: activeTab === 'switch' }"
          @click="openSwitchTab"
        >
          基金转换
        </button>
      </div>
      <div v-if="activeTab === 'order'" class="status-chips">
        <button
          v-for="chip in STATUS_CHIPS"
          :key="chip.key"
          class="chip"
          :class="{ active: query.status === chip.key }"
          @click="switchStatus(chip.key)"
        >
          {{ chip.label }}
        </button>
        <span v-if="savedViews.length" class="view-divider" />
        <button
          v-for="(view, i) in savedViews"
          :key="view.name"
          class="chip view-chip"
          @click="applyView(view)"
        >
          {{ view.name }}
          <el-icon class="view-del" :size="11" @click.stop="removeView(i)"><Close /></el-icon>
        </button>
        <button class="chip save-view" @click="saveView">+ 保存视图</button>
      </div>
      <div v-else class="status-chips">
        <button
          v-for="s in [
            { key: '', label: '全部' },
            { key: 'SUBMIT', label: '待确认' },
            { key: 'CONFIRMED', label: '已确认' },
            { key: 'CANCELLED', label: '已撤单' },
          ]"
          :key="s.key"
          class="chip"
          :class="{ active: switchQuery.status === s.key }"
          @click="switchStatus(s.key)"
        >
          {{ s.label }}
        </button>
      </div>
    </div>

    <div v-if="activeTab === 'order'" class="table card">
      <el-table v-loading="loading" :data="rows" stripe @row-click="openDetail">
        <el-table-column prop="orderNo" label="订单号" width="154" />
        <el-table-column label="类型" width="110">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as OrderRow).bizType === 0 ? 'purchase' : 'redeem'">
              {{ TYPE_LABELS[(row as OrderRow).bizType] }}
            </span>
            <span v-if="(row as OrderRow).bizType === 0 && (row as OrderRow).orderKind === 1" style="font-size: 11px; color: #0284c7; margin-left: 3px">
              认购
            </span>
            <span v-else-if="(row as OrderRow).bizType === 1 && (row as OrderRow).redeemMode === 2" style="font-size: 11px; color: #b45309; margin-left: 3px">
              清仓
            </span>
            <span v-else-if="(row as OrderRow).bizType === 1 && (row as OrderRow).redeemMode === 3" style="font-size: 11px; color: #059669; margin-left: 3px">
              T+0
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="customerName" label="客户" min-width="96" show-overflow-tooltip />
        <el-table-column prop="productName" label="产品" min-width="115" show-overflow-tooltip />
        <el-table-column label="金额（元）" width="108" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as OrderRow).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88">
          <template #default="{ row }">
            <span class="status-pill" :class="STATUS_CLASS[(row as OrderRow).status]">
              <span class="dot" />{{ (row as OrderRow).statusLabel }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="applyDate" label="申请日" width="96" />
        <el-table-column prop="confirmDate" label="预计确认日" width="96" />
        <el-table-column label="操作" width="150">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row as OrderRow)">详情</el-button>
            <el-button
              v-if="userStore.hasPerm('trade:save') && (row as OrderRow).callbackConfirmed === 1 && (row as OrderRow).status !== 'CANCELLED'"
              link
              type="warning"
              @click.stop="onCallbackConfirm(row as OrderRow, true)"
            >
              回访通过
            </el-button>
            <el-button
              v-if="userStore.hasPerm('trade:cancel') && ((row as OrderRow).status === 'SUBMIT' || ((row as OrderRow).status === 'PAID' && (row as OrderRow).callbackConfirmed === 1))"
              link
              type="danger"
              @click.stop="onCancel(row as OrderRow)"
            >
              撤单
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

    <div v-else class="table card">
      <el-table v-loading="loading" :data="switchRows" stripe>
        <el-table-column prop="switchNo" label="转换单号" width="160" />
        <el-table-column prop="customerName" label="客户" min-width="92" show-overflow-tooltip />
        <el-table-column label="转换路径" min-width="190" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ (row as SwitchOrderRow).fromProductName }}</span>
            <span style="margin: 0 5px; color: var(--text-3)">→</span>
            <span>{{ (row as SwitchOrderRow).toProductName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="转出份额" width="102" align="right">
          <template #default="{ row }">
            <span class="num">{{ Number((row as SwitchOrderRow).switchShares).toFixed(2) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="转出额 / 转入份额" width="150" align="right">
          <template #default="{ row }">
            <span class="num">¥{{ fmtMoney((row as SwitchOrderRow).outAmount) }}</span>
            <span style="color: var(--text-3); margin-left: 4px">
              ({{ (row as SwitchOrderRow).inShares ? Number((row as SwitchOrderRow).inShares).toFixed(2) : '—' }}份)
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="feeRemark" label="费率说明" min-width="150" show-overflow-tooltip />
        <el-table-column label="状态" width="88">
          <template #default="{ row }">
            <span class="status-pill" :class="STATUS_CLASS[(row as SwitchOrderRow).status]">
              <span class="dot" />{{ SWITCH_STATUS_LABELS[(row as SwitchOrderRow).status] || (row as SwitchOrderRow).status }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="applyDate" label="申请日" width="96" />
        <el-table-column label="操作" width="136">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('ta:confirm') && (row as SwitchOrderRow).status === 'SUBMIT'"
              link
              type="success"
              @click="onConfirmSwitch(row as SwitchOrderRow)"
            >
              TA确认
            </el-button>
            <el-button
              v-if="userStore.hasPerm('trade:cancel') && (row as SwitchOrderRow).status === 'SUBMIT'"
              link
              type="danger"
              @click="onCancelSwitch(row as SwitchOrderRow)"
            >
              撤单
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="switchQuery.pageNo"
        v-model:page-size="switchQuery.pageSize"
        :total="switchTotal"
        layout="total, prev, pager, next, sizes"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawerVisible" title="订单详情" size="520px">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <div class="detail-head">
            <span class="biz-tag" :class="detail.bizType === 0 ? 'purchase' : 'redeem'">
              {{ TYPE_LABELS[detail.bizType] }}
            </span>
            <span class="detail-order-no">{{ detail.orderNo }}</span>
            <span class="status-pill" :class="STATUS_CLASS[detail.status]">
              <span class="dot" />{{ detail.statusLabel }}
            </span>
          </div>

          <el-descriptions :column="2" border size="small" style="margin-top: 14px">
            <el-descriptions-item label="客户">{{ detail.customerName }}</el-descriptions-item>
            <el-descriptions-item label="产品">{{ detail.productName }}</el-descriptions-item>
            <el-descriptions-item label="金额">
              <span class="num">¥{{ fmtMoney(detail.amount) }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="确认份额">
              {{ detail.shares ? Number(detail.shares).toFixed(2) : '待确认' }}
            </el-descriptions-item>
            <el-descriptions-item v-if="detail.bizType === 1" label="在途冻结份额">
              {{ detail.frozenShares ? Number(detail.frozenShares).toFixed(2) : '—' }}
            </el-descriptions-item>
            <el-descriptions-item label="确认净值">
              {{ detail.nav ? Number(detail.nav).toFixed(4) : '待确认' }}
            </el-descriptions-item>
            <el-descriptions-item label="费用 / 费率">
              {{ detail.fee != null ? '¥' + fmtMoney(detail.fee) : '待确认' }}
              <span v-if="detail.appliedFeeRate != null" style="color: var(--text-3); margin-left: 4px">
                ({{ (Number(detail.appliedFeeRate) * 100).toFixed(2) }}%)
              </span>
            </el-descriptions-item>
            <el-descriptions-item v-if="detail.feeRemark" label="费率说明" :span="2">
              {{ detail.feeRemark }}
            </el-descriptions-item>
            <el-descriptions-item label="申请日">{{ detail.applyDate }}</el-descriptions-item>
            <el-descriptions-item label="预计确认日">{{ detail.confirmDate || '—' }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.callbackConfirmed && detail.callbackConfirmed !== 0" label="冷静期 / 回访" :span="2">
              <el-tag :type="detail.callbackConfirmed === 1 ? 'warning' : detail.callbackConfirmed === 2 ? 'success' : 'danger'" size="small">
                {{ detail.callbackConfirmed === 1 ? '待回访确认（禁止TA确认）' : detail.callbackConfirmed === 2 ? '回访已通过' : '回访拒绝撤单' }}
              </el-tag>
              <span v-if="detail.coolingUntil" style="margin-left: 8px; color: var(--text-3); font-size: 12px">
                冷静期至 {{ detail.coolingUntil.replace('T', ' ').slice(0, 16) }}
              </span>
              <span v-if="detail.callbackConfirmed === 1 && detail.status !== 'CANCELLED' && userStore.hasPerm('trade:save')" style="margin-left: 10px">
                <el-button link type="success" size="small" @click="onCallbackConfirm(detail, true)">回访通过</el-button>
                <el-button link type="danger" size="small" @click="onCallbackConfirm(detail, false)">拒绝并退款撤单</el-button>
              </span>
            </el-descriptions-item>
            <el-descriptions-item v-if="detail.deferredDate || detail.hugeFlag === 1" label="巨额赎回顺延" :span="2">
              <el-tag type="warning" size="small">触发巨额赎回</el-tag>
              <span v-if="detail.deferredDate" style="margin-left: 8px">顺延至 {{ detail.deferredDate }}</span>
            </el-descriptions-item>
          </el-descriptions>
          <div v-if="detail.cancelReason" class="cancel-reason">撤单原因：{{ detail.cancelReason }}</div>

          <div class="section-title">状态时间线</div>
          <el-timeline>
            <el-timeline-item
              v-for="log in detail.logs"
              :key="log.id"
              :timestamp="log.createTime"
              placement="top"
              type="primary"
            >
              <div class="log-title">
                {{ ACTION_LABELS[log.action] || log.action }}
                <template v-if="log.fromStatus && log.toStatus">
                  <span class="log-status">{{ log.fromStatus }} → {{ log.toStatus }}</span>
                </template>
              </div>
              <div v-if="log.remark" class="log-remark">{{ log.remark }}</div>
              <div class="log-operator">操作人：{{ log.operator }}</div>
            </el-timeline-item>
          </el-timeline>
        </template>
      </div>
    </el-drawer>

    <!-- 新建交易 -->
    <el-dialog v-model="dialogVisible" title="新建交易" width="580px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="业务类型">
          <el-radio-group v-model="form.bizType">
            <el-radio :value="0">申购</el-radio>
            <el-radio :value="1">赎回</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="form.bizType === 1" label="赎回方式">
          <el-radio-group v-model="form.redeemMode">
            <el-radio :value="0">按金额</el-radio>
            <el-radio :value="1">按份额</el-radio>
            <el-radio :value="2">一键全额清仓</el-radio>
            <el-radio :value="3" :disabled="selectedProduct?.quickRedeemEnabled !== 1">T+0快速赎回</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="客户" prop="customerId">
          <el-select
            v-model="form.customerId"
            filterable
            placeholder="输入名称搜索"
            style="width: 100%"
            :loading="customerLoading"
          >
            <el-option
              v-for="c in customers"
              :key="c.id"
              :label="`${c.name}（${c.customerNo}）`"
              :value="c.id"
              :disabled="c.status === 1"
            >
              <span>{{ c.name }}</span>
              <el-tag v-if="c.status === 1" type="danger" size="small" style="margin-left: 8px">已冻结</el-tag>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item v-if="customerAccounts.length" :label="form.bizType === 0 ? '扣款资金户' : '入账资金户'">
          <el-select v-model="form.fundAccountId" placeholder="默认主账户" style="width: 100%">
            <el-option
              v-for="acc in customerAccounts"
              :key="acc.id"
              :label="`${acc.accountNo} · ${acc.bankName}（可用 ¥${fmtMoney(acc.availableBalance ?? acc.balance)}）`"
              :value="acc.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="产品" prop="productId">
          <el-select
            v-model="form.productId"
            filterable
            placeholder="输入名称/代码搜索"
            style="width: 100%"
            :loading="productLoading"
          >
            <el-option
              v-for="p in products"
              :key="p.id"
              :label="`${p.shortName || p.name}（${p.productCode}）`"
              :value="p.id"
              :disabled="form.bizType === 0 && (p.status === 1 || p.status === 2 || p.status === 4)"
            >
              <span>{{ p.shortName || p.name }}</span>
              <el-tag v-if="p.status === 3" type="primary" size="small" style="margin-left: 8px">募集中</el-tag>
              <el-tag v-else-if="p.status === 4" type="warning" size="small" style="margin-left: 8px">封闭期</el-tag>
              <el-tag v-else-if="p.status === 1" type="warning" size="small" style="margin-left: 8px">暂停申购</el-tag>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.bizType === 0 || form.redeemMode === 0 || form.redeemMode === 3" label="交易金额">
          <el-input-number
            v-model="form.amount"
            :precision="2"
            :min="0.01"
            :max="999999999999"
            style="width: 220px"
          />
          <span style="margin-left: 8px; color: var(--text-3); font-size: 12px">元</span>
        </el-form-item>
        <el-form-item v-else-if="form.redeemMode === 1" label="赎回份额">
          <el-input-number
            v-model="form.redeemShares"
            :precision="2"
            :min="0.01"
            :max="999999999"
            style="width: 220px"
          />
          <el-button
            v-if="preview && Number(preview.availableShares) > 0"
            link
            type="primary"
            style="margin-left: 8px"
            @click="form.redeemShares = Number(preview.availableShares)"
          >
            全部可用 ({{ Number(preview.availableShares).toFixed(2) }} 份)
          </el-button>
        </el-form-item>
        <el-form-item v-else label="清仓说明">
          <el-alert
            type="info"
            :closable="false"
            title="将原子冻结并赎回当前全部可用份额（自动豁免最低保留份额限制），按 T+1 确认净值核算返款"
          />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>

        <div v-if="preview" v-loading="previewLoading" class="preview-box">
          <div v-if="preview.cutOffNotice || preview.applyDate" class="preview-row">
            <span class="preview-label">交易归属：</span>
            <span class="preview-sub">
              T 日 <strong>{{ preview.applyDate }}</strong> · 确认日 <strong>{{ preview.confirmDate }}</strong>
            </span>
            <el-tag v-if="preview.afterCutOff" type="warning" size="small" style="margin-left: 6px">15:00后T+1</el-tag>
            <el-tag v-if="preview.orderKind === 1" type="primary" size="small" style="margin-left: 6px">募集期认购</el-tag>
          </div>
          <div v-if="preview.cutOffNotice" style="font-size: 11.5px; color: #b45309; margin-bottom: 6px">
            {{ preview.cutOffNotice }}
          </div>
          <div v-if="form.bizType === 1 && preview.hugeRedeemWarning" style="margin: 6px 0; padding: 6px 8px; background: #fffbeb; border-radius: 6px">
            <div style="font-size: 12px; color: #b45309; margin-bottom: 4px">{{ preview.hugeRedeemWarning }}</div>
            <el-radio-group v-model="form.largeRedeemAction" size="small">
              <el-radio :value="0">超额部分顺延下一交易日</el-radio>
              <el-radio :value="1">撤销未确认超额部分</el-radio>
            </el-radio-group>
          </div>
          <div v-if="form.bizType === 1 && form.redeemMode === 3 && preview.quickRedeemAvailable" class="preview-row">
            <span class="preview-label">T+0 快赎剩余日限：</span>
            <strong class="num" style="color: #059669">¥{{ fmtMoney(preview.quickRedeemDailyRemaining) }}</strong>
          </div>
          <div class="preview-row">
            <span class="preview-label">风险适当性：</span>
            <span
              class="preview-badge"
              :class="{
                ok: preview.riskCheckStatus === 'MATCH',
                warn: preview.riskCheckStatus === 'MISMATCH_CONFIRMABLE',
                bad: preview.riskCheckStatus === 'MISMATCH_BLOCKED' || preview.riskCheckStatus === 'EXPIRED',
              }"
            >
              {{ preview.riskCheckMessage }}
            </span>
          </div>
          <div v-if="preview.riskCheckStatus === 'MISMATCH_CONFIRMABLE'" style="margin: 6px 0">
            <el-checkbox v-model="form.confirmRiskMismatch">
              我已充分了解该产品风险等级高于客户承受能力，确认继续提交申购
              <span v-if="preview.coolingPeriodHours && preview.coolingPeriodHours > 0" style="color: #d97706">
                （含 {{ preview.coolingPeriodHours }} 小时冷静期，需回访确认后方可份额登记）
              </span>
            </el-checkbox>
          </div>
          <div class="preview-row">
            <template v-if="form.bizType === 0">
              <span class="preview-label">资金账户可用：</span>
              <strong class="num">¥{{ fmtMoney(preview.fundAvailableBalance) }}</strong>
              <span class="preview-sub">（总 ¥{{ fmtMoney(preview.fundBalance) }} · {{ preview.isAdditionalPurchase ? '追加申购' : '首次申购' }}）</span>
            </template>
            <template v-else>
              <span class="preview-label">可用持仓份额：</span>
              <strong class="num">{{ Number(preview.availableShares).toFixed(2) }} 份</strong>
              <span class="preview-sub">（总 {{ Number(preview.totalShares).toFixed(2) }} / 冻结 {{ Number(preview.frozenShares).toFixed(2) }}）</span>
            </template>
          </div>
          <div v-if="selectedProduct" class="preview-row">
            <span class="preview-label">限额规则：</span>
            <span v-if="form.bizType === 0" class="preview-sub">
              首次最低 ¥{{ fmtMoney(selectedProduct.minPurchaseAmount || 10000) }} · 追加最低 ¥{{ fmtMoney(selectedProduct.minAddPurchaseAmount || 10000) }}
              <template v-if="selectedProduct.maxSinglePurchaseAmount"> · 单笔上限 ¥{{ fmtMoney(selectedProduct.maxSinglePurchaseAmount) }}</template>
              <template v-if="selectedProduct.dailyPurchaseLimit"> · 单日上限 ¥{{ fmtMoney(selectedProduct.dailyPurchaseLimit) }}</template>
              <template v-if="selectedProduct.maxHoldingAmount"> · 持有上限 ¥{{ fmtMoney(selectedProduct.maxHoldingAmount) }}</template>
            </span>
            <span v-else class="preview-sub">
              最低赎回 {{ Number(selectedProduct.minRedeemShares || 1).toFixed(2) }} 份 · 最低保留 {{ Number(selectedProduct.minHoldingShares || 0).toFixed(2) }} 份（全额清仓自动豁免）
            </span>
          </div>
          <div v-if="hasInputForPreview" class="preview-row">
            <span class="preview-label">预估费率：</span>
            <span class="num">{{ (Number(preview.effectiveFeeRate) * 100).toFixed(2) }}%</span>
            <el-tag v-if="preview.punitiveFeeTriggered" type="danger" size="small" style="margin-left: 6px">
              触发短期惩罚性费率
            </el-tag>
            <span class="preview-sub" style="margin-left: 6px">{{ preview.feeRemark }}</span>
          </div>
          <div v-if="hasInputForPreview" class="preview-row">
            <span class="preview-label">{{ form.bizType === 0 ? '预估确认：' : '预估净返款：' }}</span>
            <span class="num">
              {{ form.bizType === 0
                ? `${Number(preview.estimatedShares).toFixed(2)} 份（手续费 ¥${fmtMoney(preview.estimatedFee)}）`
                : `¥${fmtMoney(preview.estimatedNetOrPayout)}（毛额 ¥${fmtMoney(preview.estimatedAmount)}，费 ¥${fmtMoney(preview.estimatedFee)}，占用冻结 ${Number(preview.estimatedShares).toFixed(2)} 份）`
              }}
            </span>
          </div>
          <div v-if="!preview.pass && hasInputForPreview" class="preview-block">
            拦截原因：{{ preview.blockReason }}
          </div>
        </div>

        <div class="form-tip">
          <div v-if="tradeDateInfo" style="margin-bottom: 4px">
            <strong>交易日历预览：</strong>
            今日 {{ tradeDateInfo.baseDate }}（{{ tradeDateInfo.tradingDay ? '开市交易日' : '非交易日，受理顺延' }}），
            归属申请日（T 日）<strong class="mono">{{ tradeDateInfo.applyDate }}</strong>，
            预计确认日（T+1 交易日）<strong class="mono">{{ tradeDateInfo.confirmDate }}</strong>。
          </div>
          申购流程：T 日申请 → 缴款 → T+1 份额确认 → 登记入账；
          赎回流程：T 日申请 → 份额确认 → 返款。
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">提交订单</el-button>
      </template>
    </el-dialog>

    <!-- 发起基金转换 -->
    <el-dialog v-model="switchDialogVisible" title="发起基金转换" width="600px">
      <el-form ref="switchFormRef" :model="switchForm" :rules="switchRules" label-width="96px">
        <el-form-item label="客户" prop="customerId">
          <el-select v-model="switchForm.customerId" filterable placeholder="选择客户" style="width: 100%">
            <el-option
              v-for="c in customers"
              :key="c.id"
              :label="`${c.name}（${c.customerNo}）`"
              :value="c.id"
              :disabled="c.status === 1"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="转出产品" prop="fromProductId">
          <el-select v-model="switchForm.fromProductId" filterable placeholder="选择持有转出产品" style="width: 100%">
            <el-option
              v-for="p in products"
              :key="p.id"
              :label="`${p.shortName || p.name}（${p.productCode}）`"
              :value="p.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="转入产品" prop="toProductId">
          <el-select v-model="switchForm.toProductId" filterable placeholder="选择目标转入产品" style="width: 100%">
            <el-option
              v-for="p in products"
              :key="p.id"
              :label="`${p.shortName || p.name}（${p.productCode}）`"
              :value="p.id"
              :disabled="p.status !== 0 || p.id === switchForm.fromProductId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="转换方式">
          <el-radio-group v-model="switchForm.switchMode">
            <el-radio :value="0">按份额转出</el-radio>
            <el-radio :value="1">全额转出</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="switchForm.switchMode === 0" label="转出份额" prop="switchShares">
          <el-input-number
            v-model="switchForm.switchShares"
            :precision="2"
            :min="0.01"
            :max="999999999"
            style="width: 220px"
          />
          <el-button
            v-if="switchPreview && Number(switchPreview.fromAvailableShares) > 0"
            link
            type="primary"
            style="margin-left: 8px"
            @click="switchForm.switchShares = Number(switchPreview.fromAvailableShares)"
          >
            可用 {{ Number(switchPreview.fromAvailableShares).toFixed(2) }} 份
          </el-button>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="switchForm.remark" type="textarea" :rows="2" />
        </el-form-item>

        <div v-if="switchPreview" v-loading="switchPreviewLoading" class="preview-box">
          <div v-if="switchPreview.cutOffNotice" style="font-size: 11.5px; color: #b45309; margin-bottom: 6px">
            {{ switchPreview.cutOffNotice }}（T 日 {{ switchPreview.applyDate }} → 确认 {{ switchPreview.confirmDate }}）
          </div>
          <div class="preview-row">
            <span class="preview-label">转出持仓：</span>
            <strong class="num">{{ Number(switchPreview.fromAvailableShares).toFixed(2) }} 份可用</strong>
            <span class="preview-sub">
              （总 {{ Number(switchPreview.fromTotalShares).toFixed(2) }} / 冻结 {{ Number(switchPreview.fromFrozenShares).toFixed(2) }}）
            </span>
          </div>
          <div class="preview-row">
            <span class="preview-label">转入适当性：</span>
            <span
              class="preview-badge"
              :class="{
                ok: switchPreview.riskCheckStatus === 'MATCH',
                warn: switchPreview.riskCheckStatus === 'MISMATCH_CONFIRMABLE',
                bad: switchPreview.riskCheckStatus === 'MISMATCH_BLOCKED' || switchPreview.riskCheckStatus === 'EXPIRED',
              }"
            >
              {{ switchPreview.riskCheckMessage }}
            </span>
          </div>
          <div v-if="switchPreview.riskCheckStatus === 'MISMATCH_CONFIRMABLE'" style="margin: 4px 0">
            <el-checkbox v-model="switchForm.confirmRiskMismatch">
              客户已知晓转入产品风险等级高于风险测评等级，确认继续转换
            </el-checkbox>
          </div>
          <div class="preview-row">
            <span class="preview-label">费用明细：</span>
            <span class="num">
              转出估值 ¥{{ fmtMoney(switchPreview.estimatedOutAmount) }} · 赎回费 ¥{{ fmtMoney(switchPreview.estimatedOutFee) }} · 补差费 ¥{{ fmtMoney(switchPreview.estimatedInFee) }}
            </span>
            <el-tag v-if="switchPreview.punitiveFeeTriggered" type="danger" size="small" style="margin-left: 6px">
              触发短期惩罚性费率
            </el-tag>
          </div>
          <div class="preview-row">
            <span class="preview-label">预估转入：</span>
            <strong class="num">
              {{ Number(switchPreview.estimatedInShares).toFixed(2) }} 份（净额 ¥{{ fmtMoney(switchPreview.estimatedInNetAmount) }}）
            </strong>
          </div>
          <div v-if="!switchPreview.pass" class="preview-block">
            拦截原因：{{ switchPreview.blockReason }}
          </div>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="switchDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="switchSaving" @click="saveSwitch">确认转换</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.toolbar-spacer {
  flex: 1;
}

.tabs-card {
  margin-top: 16px;
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.type-tabs {
  display: flex;
  gap: 8px;
}

.type-tab {
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text-2);
  border-radius: var(--radius-s);
  padding: 5px 16px;
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
}

.type-tab.active {
  background: var(--blue-600);
  border-color: var(--blue-600);
  color: #fff;
}

.type-tab.redeem.active {
  background: var(--gold-500);
  border-color: var(--gold-500);
}

.status-chips {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.chip {
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--text-2);
  border-radius: 4px;
  padding: 3px 10px;
  font-size: 11.5px;
  cursor: pointer;
}

.chip.active {
  background: var(--info-bg);
  border-color: var(--blue-600);
  color: var(--blue-600);
  font-weight: 500;
}

.view-divider {
  width: 1px;
  height: 18px;
  background: var(--border-strong);
  margin: 0 4px;
}

.view-chip {
  background: var(--info-bg);
  border-color: rgba(29, 78, 216, 0.3);
  color: var(--blue-600);
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.view-del {
  cursor: pointer;
  opacity: 0.6;
}

.view-del:hover {
  opacity: 1;
}

.save-view {
  border-style: dashed;
  color: var(--text-3);
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

.detail-order-no {
  font-size: 14px;
  font-weight: 600;
  flex: 1;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  margin: 18px 0 10px;
}

.log-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-1);
}

.log-status {
  margin-left: 8px;
  font-size: 11px;
  color: var(--text-3);
  font-weight: 400;
}

.log-remark {
  font-size: 11.5px;
  color: var(--text-2);
  margin-top: 2px;
}

.log-operator {
  font-size: 11px;
  color: var(--text-3);
  margin-top: 2px;
}

.cancel-reason {
  margin-top: 10px;
  padding: 8px 12px;
  background: var(--warn-bg);
  color: var(--warn);
  border-radius: 8px;
  font-size: 12px;
}

.form-tip {
  background: var(--info-bg);
  color: var(--text-2);
  border-radius: 8px;
  padding: 8px 12px;
  font-size: 11.5px;
  margin: 0 0 4px;
}

.preview-box {
  border: 1px solid var(--border);
  background: var(--surface-2);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 10px;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.preview-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}

.preview-label {
  color: var(--text-3);
}

.preview-sub {
  color: var(--text-3);
  font-size: 11.5px;
}

.preview-badge.ok {
  color: #15803d;
  font-weight: 500;
}

.preview-badge.warn {
  color: #b45309;
  font-weight: 500;
}

.preview-badge.bad {
  color: #dc2626;
  font-weight: 600;
}

.preview-block {
  margin-top: 2px;
  padding: 6px 8px;
  border-radius: 6px;
  background: rgba(220, 38, 38, 0.08);
  color: #dc2626;
  font-weight: 500;
}
</style>
