<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import {
  cancelOrder,
  createOrder,
  getOrderDetail,
  getOrderPage,
  type OrderRow,
} from '@/api/trade'
import { batchConfirm } from '@/api/ta'
import { getCustomerPage, type CustomerRow } from '@/api/customer'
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
}

const TYPE_LABELS = ['申购', '赎回']

const loading = ref(false)
const rows = ref<OrderRow[]>([])
const total = ref(0)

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
  if (!query.bizType && !query.status) {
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
    const data = await getOrderPage({
      ...query,
      status: query.status || undefined,
    })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

function switchType(bizType: number | undefined) {
  query.bizType = bizType
  query.pageNo = 1
  load()
}

function switchStatus(status: string) {
  query.status = status
  query.pageNo = 1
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
  customerId: '' as string,
  productId: '' as string,
  amount: undefined as number | undefined,
  remark: '',
  /** 幂等键：对话框打开时生成，防网络重试/双击重复下单 */
  clientReqId: '',
})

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
  amount: [{ required: true, message: '请输入交易金额', trigger: 'blur' }],
}

async function openCreate() {
  form.bizType = 0
  form.customerId = ''
  form.productId = ''
  form.amount = undefined
  form.remark = ''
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
  await formRef.value?.validate()
  if (customerFrozen.value) {
    ElMessage.warning('客户已冻结，禁止交易')
    return
  }
  if (form.bizType === 0 && productSuspended.value) {
    ElMessage.warning('该产品已暂停申购')
    return
  }
  saving.value = true
  try {
    await createOrder({
      bizType: form.bizType,
      customerId: form.customerId,
      productId: form.productId,
      amount: yuanToFen(form.amount),
      remark: form.remark || undefined,
      clientReqId: form.clientReqId || undefined,
    })
    ElMessage.success('交易已提交，申购 T+1 确认')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

/* ---------- 撤单 ---------- */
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
      `批量确认完成：申购 ${result.confirmedPurchase} 笔（含登记）、赎回 ${result.confirmedRedeem} 笔、失败 ${result.failed} 笔`,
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
      <el-button v-if="userStore.hasPerm('trade:save')" type="primary" @click="openCreate">
        新建交易
      </el-button>
    </div>

    <div class="card tabs-card">
      <div class="type-tabs">
        <button
          class="type-tab"
          :class="{ active: query.bizType === undefined }"
          @click="switchType(undefined)"
        >
          全部
        </button>
        <button class="type-tab purchase" :class="{ active: query.bizType === 0 }" @click="switchType(0)">
          申购
        </button>
        <button class="type-tab redeem" :class="{ active: query.bizType === 1 }" @click="switchType(1)">
          赎回
        </button>
      </div>
      <div class="status-chips">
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
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe @row-click="openDetail">
        <el-table-column prop="orderNo" label="订单号" width="154" />
        <el-table-column label="类型" width="64">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as OrderRow).bizType === 0 ? 'purchase' : 'redeem'">
              {{ TYPE_LABELS[(row as OrderRow).bizType] }}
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
        <el-table-column label="操作" width="92">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row as OrderRow)">详情</el-button>
            <el-button
              v-if="userStore.hasPerm('trade:cancel') && (row as OrderRow).status === 'SUBMIT'"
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
            <el-descriptions-item label="确认净值">
              {{ detail.nav ? Number(detail.nav).toFixed(4) : '待确认' }}
            </el-descriptions-item>
            <el-descriptions-item label="费用">
              {{ detail.fee ? '¥' + fmtMoney(detail.fee) : '待确认' }}
            </el-descriptions-item>
            <el-descriptions-item label="申请日">{{ detail.applyDate }}</el-descriptions-item>
            <el-descriptions-item label="预计确认日">{{ detail.confirmDate || '—' }}</el-descriptions-item>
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
    <el-dialog v-model="dialogVisible" title="新建交易" width="520px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="业务类型">
          <el-radio-group v-model="form.bizType">
            <el-radio :value="0">申购</el-radio>
            <el-radio :value="1">赎回</el-radio>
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
              :disabled="form.bizType === 0 && p.status === 1"
            >
              <span>{{ p.shortName || p.name }}</span>
              <el-tag v-if="p.status === 1" type="warning" size="small" style="margin-left: 8px">暂停申购</el-tag>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="交易金额" prop="amount">
          <el-input-number
            v-model="form.amount"
            :precision="2"
            :min="0.01"
            :max="999999999999"
            style="width: 220px"
          />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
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
</style>
