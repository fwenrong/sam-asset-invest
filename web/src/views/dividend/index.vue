<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  announcePlan,
  createPlan,
  generateDetails,
  getDetails,
  getPlanPage,
  payPlan,
  type DividendDetail,
  type DividendPlan,
} from '@/api/dividend'
import { getProductPage, type ProductRow } from '@/api/product'
import { fenToYuan } from '@/utils/money'

const userStore = useUserStore()

const STATUS_LABELS: Record<string, string> = {
  DRAFT: '预案',
  ANNOUNCED: '已公告',
  GENERATED: '明细已生成',
  PAID: '已发放',
}
const STATUS_CLASS: Record<string, string> = {
  DRAFT: 'info',
  ANNOUNCED: 'warn',
  GENERATED: 'info',
  PAID: 'ok',
}
const METHOD_LABELS = ['现金分红', '红利再投']

const loading = ref(false)
const rows = ref<DividendPlan[]>([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, status: '', keyword: '' })

async function load() {
  loading.value = true
  try {
    const data = await getPlanPage({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      status: query.status || undefined,
      keyword: query.keyword || undefined,
    })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

function fmt(v?: string | number, digits = 2): string {
  if (v === undefined || v === null) return '—'
  return Number(v).toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

/** 金额展示：后端存分，统一转元；每份额分红（单位值）用 fmt */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

/* ---------- 详情抽屉 ---------- */
const drawerVisible = ref(false)
const detailLoading = ref(false)
const currentPlan = ref<DividendPlan | null>(null)
const details = ref<DividendDetail[]>([])

async function openDetail(row: DividendPlan) {
  drawerVisible.value = true
  detailLoading.value = true
  currentPlan.value = row
  try {
    details.value = await getDetails(row.id)
  } finally {
    detailLoading.value = false
  }
}

/* ---------- 状态链动作 ---------- */
async function onAnnounce(row: DividendPlan) {
  await ElMessageBox.confirm(`公告方案 ${row.planNo}（${row.productName}）？公告后不可修改方案内容。`, '公告', {
    type: 'warning',
  })
  await announcePlan(row.id)
  ElMessage.success('已公告')
  await load()
}

async function onGenerate(row: DividendPlan) {
  await ElMessageBox.confirm(
    `按登记日持仓为方案 ${row.planNo} 生成明细？${row.method === 1 ? '红利再投将按除息净值折算份额。' : '现金分红将按每份额分红计算金额。'}`,
    '生成明细',
    { type: 'warning' },
  )
  await generateDetails(row.id)
  ElMessage.success('明细已生成')
  await load()
}

async function onPay(row: DividendPlan) {
  const tip =
    row.method === 0
      ? '发放后将为每条明细生成返款单（可在「资金清算」页执行划款）。'
      : '发放后将按除息净值折算份额，写 TA 确认与份额台账并更新持仓。'
  await ElMessageBox.confirm(`确认发放方案 ${row.planNo}？${tip}`, '发放', { type: 'warning' })
  await payPlan(row.id)
  ElMessage.success('已发放')
  await load()
}

/* ---------- 新建方案 ---------- */
const dialogVisible = ref(false)
const saving = ref(false)
const formRef = ref()
const form = reactive({
  productId: '' as string,
  recordDate: '',
  exNavDate: '',
  payDate: '',
  dividendPerUnit: undefined as number | undefined,
  method: 0 as number,
  remark: '',
})

const products = ref<ProductRow[]>([])
const productLoading = ref(false)

const rules = {
  productId: [{ required: true, message: '请选择产品', trigger: 'change' }],
  recordDate: [{ required: true, message: '请选择权益登记日', trigger: 'change' }],
  exNavDate: [{ required: true, message: '请选择除息净值日', trigger: 'change' }],
  payDate: [{ required: true, message: '请选择发放日', trigger: 'change' }],
  dividendPerUnit: [{ required: true, message: '请输入每份额分红', trigger: 'blur' }],
}

async function openCreate() {
  Object.assign(form, {
    productId: '',
    recordDate: '',
    exNavDate: '',
    payDate: '',
    dividendPerUnit: undefined,
    method: 0,
    remark: '',
  })
  dialogVisible.value = true
  productLoading.value = true
  try {
    const p = await getProductPage({ pageNo: 1, pageSize: 200 })
    products.value = p.list
  } finally {
    productLoading.value = false
  }
}

async function save() {
  await formRef.value?.validate()
  saving.value = true
  try {
    await createPlan({
      productId: form.productId,
      recordDate: form.recordDate,
      exNavDate: form.exNavDate,
      payDate: form.payDate,
      dividendPerUnit: String(form.dividendPerUnit),
      method: form.method,
      remark: form.remark || undefined,
    })
    ElMessage.success('方案已创建（预案状态）')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="方案编号 / 产品名称"
        clearable
        style="width: 220px"
        @keyup.enter="load"
      />
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 140px">
        <el-option v-for="(label, key) in STATUS_LABELS" :key="key" :label="label" :value="key" />
      </el-select>
      <el-button type="primary" @click="load">查询</el-button>
      <div class="toolbar-spacer" />
      <el-button v-if="userStore.hasPerm('dividend:save')" type="primary" @click="openCreate">
        新建方案
      </el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe @row-click="openDetail">
        <el-table-column prop="planNo" label="方案编号" width="150" />
        <el-table-column prop="productName" label="产品" min-width="180" show-overflow-tooltip />
        <el-table-column label="分红方式" width="100">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as DividendPlan).method === 0 ? 'purchase' : 'reinvest'">
              {{ METHOD_LABELS[(row as DividendPlan).method] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="每份额分红" width="100" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as DividendPlan).dividendPerUnit, 4) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="分红总额" width="130" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as DividendPlan).totalAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="recordDate" label="登记日" width="105" />
        <el-table-column prop="exNavDate" label="除息净值日" width="110" />
        <el-table-column prop="payDate" label="发放日" width="105" />
        <el-table-column label="状态" width="105">
          <template #default="{ row }">
            <span class="status-pill" :class="STATUS_CLASS[(row as DividendPlan).status]">
              <span class="dot" />{{ STATUS_LABELS[(row as DividendPlan).status] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('dividend:save') && (row as DividendPlan).status === 'DRAFT'"
              link
              type="primary"
              @click.stop="onAnnounce(row as DividendPlan)"
            >
              公告
            </el-button>
            <el-button
              v-if="userStore.hasPerm('dividend:save') && (row as DividendPlan).status === 'ANNOUNCED'"
              link
              type="primary"
              @click.stop="onGenerate(row as DividendPlan)"
            >
              生成明细
            </el-button>
            <el-button
              v-if="userStore.hasPerm('dividend:pay') && (row as DividendPlan).status === 'GENERATED'"
              link
              type="success"
              @click.stop="onPay(row as DividendPlan)"
            >
              发放
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 明细抽屉 -->
    <el-drawer v-model="drawerVisible" title="分红方案明细" size="520px">
      <div v-loading="detailLoading">
        <template v-if="currentPlan">
          <div class="detail-head">
            <span class="biz-tag" :class="currentPlan.method === 0 ? 'purchase' : 'reinvest'">
              {{ METHOD_LABELS[currentPlan.method] }}
            </span>
            <span class="detail-no">{{ currentPlan.planNo }}</span>
            <span class="status-pill" :class="STATUS_CLASS[currentPlan.status]">
              <span class="dot" />{{ STATUS_LABELS[currentPlan.status] }}
            </span>
          </div>
          <div class="detail-sub">{{ currentPlan.productName }}</div>
          <el-descriptions :column="2" border size="small" style="margin-top: 12px">
            <el-descriptions-item label="权益登记日">{{ currentPlan.recordDate }}</el-descriptions-item>
            <el-descriptions-item label="除息净值日">{{ currentPlan.exNavDate }}</el-descriptions-item>
            <el-descriptions-item label="发放日">{{ currentPlan.payDate }}</el-descriptions-item>
            <el-descriptions-item label="每份额分红">{{ fmt(currentPlan.dividendPerUnit, 4) }}</el-descriptions-item>
          </el-descriptions>
          <div class="section-title">明细（{{ details.length }}）</div>
          <el-table :data="details" size="small" border>
            <el-table-column prop="customerName" label="客户" min-width="120" show-overflow-tooltip />
            <el-table-column label="登记份额" width="100" align="right">
              <template #default="{ row }">
                <span class="num">{{ fmt(row.holdingShares) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="分红金额" width="110" align="right">
              <template #default="{ row }">
                <span class="num">{{ fmtMoney(row.dividendAmount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="再投份额" width="100" align="right">
              <template #default="{ row }">
                <span class="num">{{ row.reinvestShares ? fmt(row.reinvestShares) : '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <span class="status-pill" :class="row.status === 'PAID' ? 'ok' : 'info'">
                  <span class="dot" />{{ row.status === 'PAID' ? '已发放' : '待发放' }}
                </span>
              </template>
            </el-table-column>
          </el-table>
        </template>
      </div>
    </el-drawer>

    <!-- 新建方案 -->
    <el-dialog v-model="dialogVisible" title="新建分红方案" width="520px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-form-item label="产品" prop="productId">
          <el-select v-model="form.productId" filterable style="width: 100%" :loading="productLoading">
            <el-option
              v-for="p in products"
              :key="p.id"
              :label="`${p.shortName || p.name}（${p.productCode}）`"
              :value="p.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="权益登记日" prop="recordDate">
          <el-date-picker v-model="form.recordDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
        </el-form-item>
        <el-form-item label="除息净值日" prop="exNavDate">
          <el-date-picker v-model="form.exNavDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
        </el-form-item>
        <el-form-item label="发放日" prop="payDate">
          <el-date-picker v-model="form.payDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
        </el-form-item>
        <el-form-item label="每份额分红" prop="dividendPerUnit">
          <el-input-number v-model="form.dividendPerUnit" :precision="4" :step="0.01" :min="0.0001" style="width: 200px" />
        </el-form-item>
        <el-form-item label="分红方式">
          <el-radio-group v-model="form.method">
            <el-radio :value="0">现金分红</el-radio>
            <el-radio :value="1">红利再投</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
          <div style="font-size: 11.5px; color: var(--text-3); margin-top: 4px">
            登记日 / 除息净值日 / 发放日如遇非交易日，提交时将按交易日历顺延至最近开市日。
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存预案</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.toolbar-spacer {
  flex: 1;
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

.detail-no {
  font-size: 14px;
  font-weight: 600;
  flex: 1;
}

.detail-sub {
  font-size: 12px;
  color: var(--text-3);
  margin-top: 4px;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  margin: 16px 0 8px;
}
</style>
