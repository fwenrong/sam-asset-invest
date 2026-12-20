<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  createAipPlan,
  executeAipOnce,
  getAipLogs,
  getAipPage,
  pauseAipPlan,
  previewOrder,
  resumeAipPlan,
  runDueAipPlans,
  terminateAipPlan,
  type AipExecLogRow,
  type AipPlanRow,
  type OrderPreviewResp,
} from '@/api/trade'
import { getCustomerPage, type CustomerRow } from '@/api/customer'
import { getProductPage, type ProductRow } from '@/api/product'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()

const WEEK_NAMES = ['', '周一', '周二', '周三', '周四', '周五', '周六', '周日']
const STATUS_LABELS: Record<string, string> = {
  ACTIVE: '定投中',
  PAUSED: '已暂停',
  TERMINATED: '已终止',
}
const STATUS_CLASS: Record<string, string> = {
  ACTIVE: 'ok',
  PAUSED: 'info',
  TERMINATED: 'frozen',
}

const loading = ref(false)
const rows = ref<AipPlanRow[]>([])
const total = ref(0)
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  status: '',
  keyword: '',
})

async function load() {
  loading.value = true
  try {
    const res = await getAipPage({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      status: query.status || undefined,
      keyword: query.keyword || undefined,
    })
    rows.value = res.list
    total.value = Number(res.total)
  } finally {
    loading.value = false
  }
}

function formatCycle(row: AipPlanRow): string {
  if (row.cycleType === 'DAILY') return '每个交易日'
  if (row.cycleType === 'WEEKLY') return `每周 ${WEEK_NAMES[row.cycleValue] || row.cycleValue}`
  return `每月 ${row.cycleValue} 日`
}

function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

/* ---------- 新建定投计划 ---------- */
const dialogVisible = ref(false)
const saving = ref(false)
const formRef = ref()
const customers = ref<CustomerRow[]>([])
const products = ref<ProductRow[]>([])
const preview = ref<OrderPreviewResp | null>(null)

const form = reactive({
  customerId: '',
  productId: '',
  amount: 1000 as number | undefined,
  cycleType: 'MONTHLY' as 'DAILY' | 'WEEKLY' | 'MONTHLY',
  cycleValue: 10,
  firstExecDate: '',
  confirmRiskMismatch: false,
  remark: '',
})

const rules = {
  customerId: [{ required: true, message: '请选择客户', trigger: 'change' }],
  productId: [{ required: true, message: '请选择产品', trigger: 'change' }],
  amount: [{ required: true, message: '请输入每期定投金额', trigger: 'blur' }],
}

async function openCreate() {
  form.customerId = ''
  form.productId = ''
  form.amount = 1000
  form.cycleType = 'MONTHLY'
  form.cycleValue = 10
  form.firstExecDate = ''
  form.confirmRiskMismatch = false
  form.remark = ''
  preview.value = null
  dialogVisible.value = true
  const [c, p] = await Promise.all([
    getCustomerPage({ pageNo: 1, pageSize: 200 }),
    getProductPage({ pageNo: 1, pageSize: 200 }),
  ])
  customers.value = c.list
  products.value = p.list
}

watch(
  () => [dialogVisible.value, form.customerId, form.productId, form.amount] as const,
  async ([open, cId, pId, amt]) => {
    form.confirmRiskMismatch = false
    if (!open || !cId || !pId || !amt || amt <= 0) {
      preview.value = null
      return
    }
    try {
      preview.value = await previewOrder({
        bizType: 0,
        customerId: cId,
        productId: pId,
        amount: yuanToFen(amt),
      })
    } catch {
      preview.value = null
    }
  },
)

watch(
  () => form.cycleType,
  (t) => {
    if (t === 'DAILY') form.cycleValue = 1
    else if (t === 'WEEKLY' && form.cycleValue > 7) form.cycleValue = 1
  },
)

async function save() {
  if (formRef.value) {
    const valid = await formRef.value.validate().catch(() => false)
    if (!valid) {
      ElMessage.warning('请完善定投计划必填信息')
      return
    }
  }
  if (preview.value && preview.value.riskCheckStatus === 'MISMATCH_CONFIRMABLE' && !form.confirmRiskMismatch) {
    ElMessage.warning('请先确认客户适当性风险越级声明')
    return
  }
  saving.value = true
  try {
    await createAipPlan({
      customerId: form.customerId,
      productId: form.productId,
      amount: yuanToFen(form.amount),
      cycleType: form.cycleType,
      cycleValue: form.cycleValue,
      firstExecDate: form.firstExecDate || undefined,
      confirmRiskMismatch: form.confirmRiskMismatch || undefined,
      remark: form.remark || undefined,
    })
    ElMessage.success('定投计划已创建，将按交易日历自动扣款')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

/* ---------- 计划状态变更与执行 ---------- */
async function onPause(row: AipPlanRow) {
  await pauseAipPlan(row.id)
  ElMessage.success('定投计划已暂停')
  await load()
}

async function onResume(row: AipPlanRow) {
  await resumeAipPlan(row.id)
  ElMessage.success('定投计划已恢复')
  await load()
}

async function onTerminate(row: AipPlanRow) {
  await ElMessageBox.confirm(`确认永久终止定投计划 ${row.planNo}？终止后不可恢复。`, '终止定投', {
    type: 'warning',
  })
  await terminateAipPlan(row.id)
  ElMessage.success('定投计划已终止')
  await load()
}

async function onExecuteOnce(row: AipPlanRow) {
  await ElMessageBox.confirm(
    `立即为计划 ${row.planNo}（${row.customerName} · ${row.productName} · ¥${fmtMoney(row.amount)}）执行一期扣款？`,
    '立即执行一期定投',
    { type: 'info' },
  )
  const log = await executeAipOnce(row.id)
  if (log.status === 'SUCCESS') {
    ElMessage.success(log.message || '定投扣款成功')
  } else {
    ElMessage.warning(`本期扣款未成功（已记录失败日志）：${log.message}`)
  }
  await load()
}

const dueRunning = ref(false)
async function onRunDue() {
  dueRunning.value = true
  try {
    const res = await runDueAipPlans()
    ElMessage.success(`到期定投批处理完成：成功 ${res.success} 笔、失败 ${res.failed} 笔`)
    await load()
  } finally {
    dueRunning.value = false
  }
}

/* ---------- 执行日志抽屉 ---------- */
const logDrawerVisible = ref(false)
const logLoading = ref(false)
const currentPlan = ref<AipPlanRow | null>(null)
const logs = ref<AipExecLogRow[]>([])
const logTotal = ref(0)
const logQuery = reactive({ pageNo: 1, pageSize: 10 })

async function openLogs(row: AipPlanRow) {
  currentPlan.value = row
  logQuery.pageNo = 1
  logDrawerVisible.value = true
  await loadLogs()
}

async function loadLogs() {
  if (!currentPlan.value) return
  logLoading.value = true
  try {
    const res = await getAipLogs({
      planId: currentPlan.value.id,
      pageNo: logQuery.pageNo,
      pageSize: logQuery.pageSize,
    })
    logs.value = res.list
    logTotal.value = Number(res.total)
  } finally {
    logLoading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="计划编号 / 客户 / 产品"
        clearable
        style="width: 220px"
        @keyup.enter="load"
      />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="load">
        <el-option label="定投中" value="ACTIVE" />
        <el-option label="已暂停" value="PAUSED" />
        <el-option label="已终止" value="TERMINATED" />
      </el-select>
      <el-button type="primary" @click="load">查询</el-button>
      <div class="toolbar-spacer" />
      <el-button
        v-if="userStore.hasPerm('trade:aip:save')"
        type="success"
        plain
        :loading="dueRunning"
        @click="onRunDue"
      >
        执行到期定投
      </el-button>
      <el-button v-if="userStore.hasPerm('trade:aip:save')" type="primary" @click="openCreate">
        新建定投计划
      </el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="planNo" label="计划编号" width="142" show-overflow-tooltip />
        <el-table-column prop="customerName" label="客户" min-width="82" show-overflow-tooltip />
        <el-table-column prop="productName" label="定投产品" min-width="115" show-overflow-tooltip />
        <el-table-column label="每期金额(元)" width="106" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as AipPlanRow).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="定投周期" width="94">
          <template #default="{ row }">{{ formatCycle(row as AipPlanRow) }}</template>
        </el-table-column>
        <el-table-column prop="nextExecDate" label="下次扣款日" width="100" />
        <el-table-column label="累计成功" width="124" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ (row as AipPlanRow).totalCount }} 期 · ¥{{ fmtMoney((row as AipPlanRow).totalAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="84">
          <template #default="{ row }">
            <span class="status-pill" :class="STATUS_CLASS[(row as AipPlanRow).status]">
              <span class="dot" />{{ STATUS_LABELS[(row as AipPlanRow).status] || (row as AipPlanRow).status }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="lastExecMsg" label="最近执行说明" min-width="120" show-overflow-tooltip />
        <el-table-column label="操作" width="208" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openLogs(row as AipPlanRow)">记录</el-button>
            <template v-if="userStore.hasPerm('trade:aip:save')">
              <el-button
                v-if="(row as AipPlanRow).status === 'ACTIVE'"
                link
                type="success"
                @click="onExecuteOnce(row as AipPlanRow)"
              >
                执行一期
              </el-button>
              <el-button
                v-if="(row as AipPlanRow).status === 'ACTIVE'"
                link
                type="warning"
                @click="onPause(row as AipPlanRow)"
              >
                暂停
              </el-button>
              <el-button
                v-if="(row as AipPlanRow).status === 'PAUSED'"
                link
                type="primary"
                @click="onResume(row as AipPlanRow)"
              >
                恢复
              </el-button>
              <el-button
                v-if="(row as AipPlanRow).status !== 'TERMINATED'"
                link
                type="danger"
                @click="onTerminate(row as AipPlanRow)"
              >
                终止
              </el-button>
            </template>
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

    <!-- 新建定投计划弹窗 -->
    <el-dialog v-model="dialogVisible" title="新建基金定投计划" width="560px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="105px">
        <el-form-item label="客户" prop="customerId">
          <el-select v-model="form.customerId" filterable placeholder="选择客户" style="width: 100%">
            <el-option
              v-for="c in customers"
              :key="c.id"
              :label="`${c.name}（${c.customerNo}）`"
              :value="c.id"
              :disabled="c.status === 1"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="定投产品" prop="productId">
          <el-select v-model="form.productId" filterable placeholder="选择产品" style="width: 100%">
            <el-option
              v-for="p in products"
              :key="p.id"
              :label="`${p.shortName || p.name}（${p.productCode}）`"
              :value="p.id"
              :disabled="p.status !== 0"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="每期金额（元）" prop="amount">
          <el-input-number v-model="form.amount" :precision="2" :min="1" :max="999999999" style="width: 220px" />
        </el-form-item>
        <el-form-item label="定投周期">
          <el-radio-group v-model="form.cycleType">
            <el-radio value="DAILY">每日</el-radio>
            <el-radio value="WEEKLY">每周</el-radio>
            <el-radio value="MONTHLY">每月</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="form.cycleType === 'WEEKLY'" label="扣款星期">
          <el-select v-model="form.cycleValue" style="width: 160px">
            <el-option v-for="d in [1, 2, 3, 4, 5]" :key="d" :label="WEEK_NAMES[d]" :value="d" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.cycleType === 'MONTHLY'" label="每月扣款日">
          <el-input-number v-model="form.cycleValue" :min="1" :max="28" style="width: 160px" />
          <span style="margin-left: 8px; color: var(--text-3); font-size: 12px">遇非交易日自动顺延至下一开市日</span>
        </el-form-item>
        <el-form-item label="首次扣款日">
          <el-date-picker
            v-model="form.firstExecDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="留空按周期自动计算"
            clearable
          />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>

        <div v-if="preview" class="preview-box">
          <div class="preview-row">
            <span class="preview-label">风险适当性：</span>
            <span>{{ preview.riskCheckMessage }}</span>
          </div>
          <div v-if="preview.riskCheckStatus === 'MISMATCH_CONFIRMABLE'" style="margin-top: 6px">
            <el-checkbox v-model="form.confirmRiskMismatch">
              客户已了解风险越级说明并签署定投风险确认
            </el-checkbox>
          </div>
          <div class="preview-row">
            <span class="preview-label">资金账户可用：</span>
            <strong class="num">¥{{ fmtMoney(preview.fundAvailableBalance) }}</strong>
            <span style="margin-left: 8px; color: var(--text-3)">
              预估申购费率 {{ (Number(preview.effectiveFeeRate) * 100).toFixed(2) }}%
            </span>
          </div>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">确认开通</el-button>
      </template>
    </el-dialog>

    <!-- 执行记录抽屉 -->
    <el-drawer
      v-model="logDrawerVisible"
      :title="`定投执行记录 · ${currentPlan?.planNo || ''}`"
      size="600px"
    >
      <el-table v-loading="logLoading" :data="logs" stripe size="small">
        <el-table-column prop="execDate" label="扣款日期" width="102" />
        <el-table-column label="状态" width="84">
          <template #default="{ row }">
            <el-tag :type="(row as AipExecLogRow).status === 'SUCCESS' ? 'success' : 'danger'" size="small">
              {{ (row as AipExecLogRow).status === 'SUCCESS' ? '成功' : '失败' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="金额（元）" width="100" align="right">
          <template #default="{ row }">{{ fmtMoney((row as AipExecLogRow).amount) }}</template>
        </el-table-column>
        <el-table-column prop="orderNo" label="生成订单号" width="150" show-overflow-tooltip />
        <el-table-column prop="message" label="执行结果说明" min-width="160" show-overflow-tooltip />
      </el-table>
      <el-pagination
        v-model:current-page="logQuery.pageNo"
        v-model:page-size="logQuery.pageSize"
        :total="logTotal"
        layout="total, prev, pager, next"
        style="margin-top: 12px; justify-content: flex-end"
        @change="loadLogs"
      />
    </el-drawer>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';
.preview-box {
  background: var(--bg-soft, #f7f9fc);
  border: 1px solid var(--border-color, #e4e9f2);
  border-radius: 6px;
  padding: 10px 12px;
  font-size: 13px;
}
.preview-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 4px;
}
.preview-label {
  color: var(--text-2, #4e5969);
  margin-right: 4px;
}
</style>
