<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  confirmArrival,
  confirmPayoutArrival,
  createFlow,
  ensureBills,
  executeTransfer,
  getBankReconcilePage,
  getBillPage,
  getFlowPage,
  getSummary,
  importBankReconcile,
  matchFlow,
  resolveBankReconcile,
  runBankReconcile,
  type BankReconcileRow,
  type FlowRow,
  type SettlementBill,
} from '@/api/settlement'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()

const TAB = { PURCHASE: 0, REDEEM: 1, FLOW: 2, RECONCILE: 3 }
const activeTab = ref<number>(TAB.PURCHASE)

const BILL_STATUS_LABELS: Record<string, string> = {
  PENDING: '待确认',
  ARRIVED: '已到账',
  TRANSFERRED: '已划出',
  COMPLETED: '已完成',
  CANCELLED: '已作废',
}
const BILL_STATUS_CLASS: Record<string, string> = {
  PENDING: 'info',
  ARRIVED: 'ok',
  TRANSFERRED: 'warn',
  COMPLETED: 'ok',
  CANCELLED: 'frozen',
}

const loading = ref(false)
const rows = ref<SettlementBill[]>([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, status: '', keyword: '' })

const summary = ref<Record<string, { count: number; amount: string }>>({})

const kpis = computed(() => [
  {
    label: '待收缴款',
    value: summary.value.purchasePending,
    cls: 'gold',
  },
  {
    label: '今日已到账缴款',
    value: summary.value.purchaseArrived,
    cls: 'up',
  },
  {
    label: '待划返款',
    value: summary.value.redeemPending,
    cls: 'info',
  },
  {
    label: '已划出返款',
    value: summary.value.redeemTransferred,
    cls: 'down',
  },
])

/** 金额展示：后端存分，统一转元（千分位 + 2 位小数） */
function fmtMoney(v?: string | number): string {
  if (!v) return '0.00'
  return fenToYuan(v)
}

async function load() {
  loading.value = true
  try {
    // 打开/刷新清算页时幂等补齐待缴款申购订单的缴款单
    await ensureBills()
    const [page, s] = await Promise.all([
      getBillPage({
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        bizType: activeTab.value,
        status: query.status || undefined,
        keyword: query.keyword || undefined,
      }),
      getSummary(),
    ])
    rows.value = page.list
    total.value = Number(page.total)
    summary.value = s
  } finally {
    loading.value = false
  }
}

function switchTab(tab: number) {
  activeTab.value = tab
  query.pageNo = 1
  query.status = ''
  if (tab === TAB.FLOW) {
    loadFlow()
  } else if (tab === TAB.RECONCILE) {
    loadReconcile()
  } else {
    load()
  }
}

/* ---------- 确认动作 ---------- */
async function onConfirmArrival(row: SettlementBill) {
  await ElMessageBox.confirm(
    `确认缴款单 ${row.billNo} 到账？到账后申购订单 ${row.orderNo} 将推进为「已缴款」。`,
    '确认到账',
    { type: 'warning' },
  )
  await confirmArrival(row.id)
  ElMessage.success('缴款已确认到账')
  await load()
}

async function onTransfer(row: SettlementBill) {
  const payerTip = row.channelAccountNo
    ? `自产品专户 ${row.channelBankName || ''}（尾号 ${row.channelAccountNo.slice(-4)}）`
    : '（产品未配置专户，划款后需人工匹配流水）'
  await ElMessageBox.confirm(
    `确认${payerTip}向 ${row.bankName || '客户账户'}（尾号 ${row.bankAccountNo?.slice(-4) || '****'}）划款 ¥${fmtMoney(row.amount)}？划款后银行流水将自动匹配确认到账。`,
    '执行划款',
    { type: 'warning' },
  )
  await executeTransfer(row.id)
  ElMessage.success('划款已执行，银行流水自动匹配中；未自动匹配的可在「银行流水」页签人工匹配')
  await load()
}

async function onPayoutArrival(row: SettlementBill) {
  await ElMessageBox.confirm(
    `确认返款单 ${row.billNo} 到账？到账后赎回订单 ${row.orderNo} 将推进为「已完成」。`,
    '到账确认',
    { type: 'warning' },
  )
  await confirmPayoutArrival(row.id)
  ElMessage.success('返款已完成')
  await load()
}

/* ---------- 银行流水页签 ---------- */
const FLOW_STATUS_LABELS: Record<string, string> = { UNMATCHED: '待匹配', MATCHED: '已匹配' }

const flowLoading = ref(false)
const flowRows = ref<FlowRow[]>([])
const flowTotal = ref(0)
const flowQuery = reactive({
  pageNo: 1,
  pageSize: 10,
  direction: undefined as number | undefined,
  status: '',
  keyword: '',
})

async function loadFlow() {
  flowLoading.value = true
  try {
    const data = await getFlowPage({ ...flowQuery, status: flowQuery.status || undefined })
    flowRows.value = data.list
    flowTotal.value = Number(data.total)
  } finally {
    flowLoading.value = false
  }
}

/** 登记银行流水（出金流水登记后自动尝试匹配 TRANSFERRED 返款单） */
const flowDialogVisible = ref(false)
const flowSaving = ref(false)
const flowForm = reactive({
  txnNo: '',
  direction: 1 as number,
  amount: undefined as number | undefined,
  accountNo: '',
  counterAccountNo: '',
  counterAccountName: '',
  summary: '',
})

function openFlowCreate() {
  Object.assign(flowForm, {
    txnNo: '',
    direction: 1,
    amount: undefined,
    accountNo: '',
    counterAccountNo: '',
    counterAccountName: '',
    summary: '',
  })
  flowDialogVisible.value = true
}

async function saveFlow() {
  if (!flowForm.txnNo.trim()) {
    ElMessage.warning('请填写银行流水号')
    return
  }
  if (!flowForm.amount || flowForm.amount <= 0) {
    ElMessage.warning('请填写有效金额')
    return
  }
  flowSaving.value = true
  try {
    await createFlow({
      txnNo: flowForm.txnNo.trim(),
      direction: flowForm.direction,
      amount: yuanToFen(flowForm.amount),
      accountNo: flowForm.accountNo.trim() || undefined,
      counterAccountNo: flowForm.counterAccountNo.trim() || undefined,
      counterAccountName: flowForm.counterAccountName.trim() || undefined,
      summary: flowForm.summary.trim() || undefined,
    })
    ElMessage.success('流水已登记（出金流水已自动尝试匹配返款单）')
    flowDialogVisible.value = false
    await loadFlow()
  } finally {
    flowSaving.value = false
  }
}

/** 人工匹配：UNMATCHED 出金流水 ↔ TRANSFERRED 返款单（金额一致优先） */
const matchDialogVisible = ref(false)
const matchTxn = ref<FlowRow | null>(null)
const candidates = ref<SettlementBill[]>([])
const selectedBillId = ref('')
const matchSaving = ref(false)

async function openMatch(row: FlowRow) {
  matchTxn.value = row
  selectedBillId.value = ''
  const data = await getBillPage({ pageNo: 1, pageSize: 50, bizType: 1, status: 'TRANSFERRED' })
  // 金额与流水一致的候选排前面
  candidates.value = [...data.list].sort(
    (a, b) => Number(Number(b.amount) === Number(row.amount)) - Number(Number(a.amount) === Number(row.amount)),
  )
  matchDialogVisible.value = true
}

async function confirmMatch() {
  if (!matchTxn.value || !selectedBillId.value) {
    ElMessage.warning('请先选择要匹配的返款单')
    return
  }
  matchSaving.value = true
  try {
    await matchFlow(matchTxn.value.id, selectedBillId.value)
    ElMessage.success('匹配成功，返款单已确认到账')
    matchDialogVisible.value = false
    await loadFlow()
  } finally {
    matchSaving.value = false
  }
}

/* ---------- 三方对账单页签 ---------- */
const RECONCILE_STATUS_LABELS: Record<string, string> = {
  MATCHED: '已平账',
  AMOUNT_MISMATCH: '金额差异',
  BANK_ONLY: '银行长款',
  SYS_ONLY: '系统长款',
}
const RECONCILE_STATUS_TAG: Record<string, string> = {
  MATCHED: 'success',
  AMOUNT_MISMATCH: 'danger',
  BANK_ONLY: 'warning',
  SYS_ONLY: 'warning',
}

const reconcileLoading = ref(false)
const reconcileRows = ref<BankReconcileRow[]>([])
const reconcileTotal = ref(0)
const reconcileQuery = reactive({
  pageNo: 1,
  pageSize: 10,
  statementDate: new Date().toISOString().slice(0, 10),
  matchStatus: '',
  resolved: undefined as number | undefined,
})

async function loadReconcile() {
  reconcileLoading.value = true
  try {
    const data = await getBankReconcilePage({
      pageNo: reconcileQuery.pageNo,
      pageSize: reconcileQuery.pageSize,
      statementDate: reconcileQuery.statementDate || undefined,
      matchStatus: reconcileQuery.matchStatus || undefined,
      resolved: reconcileQuery.resolved,
    })
    reconcileRows.value = data.list
    reconcileTotal.value = Number(data.total)
  } finally {
    reconcileLoading.value = false
  }
}

const reconcileDialogVisible = ref(false)
const reconcileSaving = ref(false)
const reconcileForm = reactive({
  statementDate: new Date().toISOString().slice(0, 10),
  csvContent: 'txnNo,direction,amountFen,accountNo,counterAccountNo,counterAccountName,orderNo,summary\n',
})

function openReconcileImport() {
  reconcileForm.statementDate = reconcileQuery.statementDate || new Date().toISOString().slice(0, 10)
  reconcileDialogVisible.value = true
}

async function onImportReconcile() {
  if (!reconcileForm.csvContent.trim()) {
    ElMessage.warning('请粘贴银行对账单 CSV 内容')
    return
  }
  reconcileSaving.value = true
  try {
    const res = await importBankReconcile({
      statementDate: reconcileForm.statementDate || undefined,
      csvContent: reconcileForm.csvContent,
    })
    ElMessage.success(
      `对账完成：共导入 ${res.importedCount} 条，匹配 ${res.matchedCount} 条，异常 ${res.amountMismatchCount + res.bankOnlyCount + res.sysOnlyCount} 条`,
    )
    reconcileDialogVisible.value = false
    reconcileQuery.statementDate = reconcileForm.statementDate
    await loadReconcile()
    await load()
  } finally {
    reconcileSaving.value = false
  }
}

async function onRunReconcile() {
  reconcileLoading.value = true
  try {
    const res = await runBankReconcile(reconcileQuery.statementDate || undefined)
    ElMessage.success(
      `勾兑完成：新匹配 ${res.newlyMatched} 条，待核销异常 ${res.openDiscrepancies} 条`,
    )
    await loadReconcile()
    await load()
  } finally {
    reconcileLoading.value = false
  }
}

async function onResolveReconcile(row: BankReconcileRow) {
  const { value } = await ElMessageBox.prompt(
    `确认对账差异「${row.batchNo} / ${row.bankTxnNo || row.billNo || ''}」已线下查明并人工核销？请输入核销说明：`,
    '人工核销平账',
    { inputPlaceholder: '如：银行隔日入账已人工核实' },
  )
  await resolveBankReconcile({ id: row.id, remark: value || '人工核销平账' })
  ElMessage.success('已核销平账')
  await loadReconcile()
}

onMounted(load)
</script>

<template>
  <div>
    <div class="kpi-grid">
      <div v-for="k in kpis" :key="k.label" class="kpi card">
        <div class="kpi-label">{{ k.label }}</div>
        <div class="kpi-value num" :class="k.cls">
          ¥{{ fmtMoney(k.value?.amount) }}
          <span class="kpi-count">（{{ k.value?.count || 0 }} 笔）</span>
        </div>
      </div>
    </div>

    <div class="card tabs-card">
      <div class="type-tabs">
        <button class="type-tab" :class="{ active: activeTab === TAB.PURCHASE }" @click="switchTab(TAB.PURCHASE)">
          缴款单（申购）
        </button>
        <button class="type-tab redeem" :class="{ active: activeTab === TAB.REDEEM }" @click="switchTab(TAB.REDEEM)">
          返款单（赎回/分红）
        </button>
        <button class="type-tab flow" :class="{ active: activeTab === TAB.FLOW }" @click="switchTab(TAB.FLOW)">
          银行流水
        </button>
        <button class="type-tab flow" :class="{ active: activeTab === TAB.RECONCILE }" @click="switchTab(TAB.RECONCILE)">
          三方对账单
        </button>
      </div>
      <div v-if="activeTab === TAB.PURCHASE || activeTab === TAB.REDEEM" class="filter-row">
        <el-input
          v-model="query.keyword"
          placeholder="单据号 / 客户 / 订单号"
          clearable
          style="width: 240px"
          @keyup.enter="load"
        />
        <el-select v-model="query.status" placeholder="状态" clearable style="width: 130px">
          <el-option
            v-for="(label, key) in BILL_STATUS_LABELS"
            :key="key"
            :label="label"
            :value="key"
          />
        </el-select>
        <el-button type="primary" @click="load">查询</el-button>
      </div>
      <div v-else-if="activeTab === TAB.FLOW" class="filter-row">
        <el-input
          v-model="flowQuery.keyword"
          placeholder="流水号 / 本方账户 / 对方账户 / 户名"
          clearable
          style="width: 260px"
          @keyup.enter="loadFlow"
        />
        <el-select v-model="flowQuery.direction" placeholder="方向" clearable style="width: 110px">
          <el-option label="入金" :value="0" />
          <el-option label="出金" :value="1" />
        </el-select>
        <el-select v-model="flowQuery.status" placeholder="匹配状态" clearable style="width: 120px">
          <el-option label="待匹配" value="UNMATCHED" />
          <el-option label="已匹配" value="MATCHED" />
        </el-select>
        <el-button type="primary" @click="loadFlow">查询</el-button>
        <el-button v-if="userStore.hasPerm('settle:flow')" type="primary" plain @click="openFlowCreate">
          登记流水
        </el-button>
      </div>
      <div v-else-if="activeTab === TAB.RECONCILE" class="filter-row">
        <el-date-picker
          v-model="reconcileQuery.statementDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="对账日期"
          clearable
          style="width: 150px"
        />
        <el-select v-model="reconcileQuery.matchStatus" placeholder="勾兑状态" clearable style="width: 130px">
          <el-option v-for="(label, key) in RECONCILE_STATUS_LABELS" :key="key" :label="label" :value="key" />
        </el-select>
        <el-select v-model="reconcileQuery.resolved" placeholder="核销状态" clearable style="width: 120px">
          <el-option label="待处理" :value="0" />
          <el-option label="已平账" :value="1" />
        </el-select>
        <el-button type="primary" @click="loadReconcile">查询</el-button>
        <el-button v-if="userStore.hasPerm('settle:flow')" type="success" plain @click="openReconcileImport">
          导入银行对账单(CSV)
        </el-button>
        <el-button v-if="userStore.hasPerm('settle:flow')" type="warning" plain @click="onRunReconcile">
          重跑日终勾兑
        </el-button>
      </div>
    </div>

    <!-- 三方对账单页签 -->
    <div v-if="activeTab === TAB.RECONCILE" class="table card">
      <el-table v-loading="reconcileLoading" :data="reconcileRows" stripe>
        <el-table-column prop="statementDate" label="对账日" width="108" />
        <el-table-column prop="batchNo" label="批次号" width="145" />
        <el-table-column prop="bankTxnNo" label="银行流水号" min-width="150" show-overflow-tooltip />
        <el-table-column label="方向" width="70" align="center">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as BankReconcileRow).direction === 1 ? 'redeem' : 'purchase'">
              {{ (row as BankReconcileRow).direction === 1 ? '出金' : '入金' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="银行金额" width="115" align="right">
          <template #default="{ row }">
            <span class="num">{{ (row as BankReconcileRow).bankAmount != null ? fmtMoney((row as BankReconcileRow).bankAmount) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="系统金额" width="115" align="right">
          <template #default="{ row }">
            <span class="num">{{ (row as BankReconcileRow).billAmount != null ? fmtMoney((row as BankReconcileRow).billAmount) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="billNo" label="关联单据号" width="150" show-overflow-tooltip />
        <el-table-column prop="ourAccountNo" label="本方账户" width="150" show-overflow-tooltip />
        <el-table-column label="勾兑结果" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="(RECONCILE_STATUS_TAG[(row as BankReconcileRow).matchStatus] || 'info') as any" size="small">
              {{ RECONCILE_STATUS_LABELS[(row as BankReconcileRow).matchStatus] || (row as BankReconcileRow).matchStatus }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="核销" width="84" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as BankReconcileRow).resolved === 1 ? 'success' : 'danger'" size="small">
              {{ (row as BankReconcileRow).resolved === 1 ? '已平账' : '待核销' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="resolveRemark" label="备注 / 核销说明" min-width="160" show-overflow-tooltip />
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('settle:flow') && (row as BankReconcileRow).resolved === 0"
              link
              type="primary"
              @click="onResolveReconcile(row as BankReconcileRow)"
            >
              人工核销
            </el-button>
            <span v-else>—</span>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="reconcileQuery.pageNo"
        v-model:page-size="reconcileQuery.pageSize"
        :total="reconcileTotal"
        layout="total, prev, pager, next, sizes"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadReconcile"
      />
    </div>

    <!-- 银行流水页签 -->
    <div v-else-if="activeTab === TAB.FLOW" class="table card">
      <el-table v-loading="flowLoading" :data="flowRows" stripe>
        <el-table-column prop="txnNo" label="银行流水号" width="180" />
        <el-table-column label="方向" width="80" align="center">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as FlowRow).direction === 1 ? 'redeem' : 'purchase'">
              {{ (row as FlowRow).direction === 1 ? '出金' : '入金' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="金额（元）" width="130" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as FlowRow).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="本方账户（产品侧）" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            {{ (row as FlowRow).accountNo || '—' }}
          </template>
        </el-table-column>
        <el-table-column label="对方账户（客户侧）" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            {{ (row as FlowRow).counterAccountNo || '—' }}
            <span v-if="(row as FlowRow).counterAccountName" class="bank-no">
              {{ (row as FlowRow).counterAccountName }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="摘要" min-width="140" show-overflow-tooltip />
        <el-table-column prop="txnTime" label="交易时间" width="170" />
        <el-table-column label="来源" width="80">
          <template #default="{ row }">
            {{ (row as FlowRow).channel === 'manual' ? '人工' : (row as FlowRow).channel }}
          </template>
        </el-table-column>
        <el-table-column label="匹配状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as FlowRow).status === 'MATCHED' ? 'success' : 'warning'" size="small">
              {{ FLOW_STATUS_LABELS[(row as FlowRow).status] || (row as FlowRow).status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="matchedTime" label="匹配时间" width="170" />
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="
                userStore.hasPerm('settle:flow') &&
                  (row as FlowRow).status === 'UNMATCHED' &&
                  (row as FlowRow).direction === 1
              "
              link
              type="primary"
              @click="openMatch(row as FlowRow)"
            >
              人工匹配
            </el-button>
            <span v-else>—</span>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="flowQuery.pageNo"
        v-model:page-size="flowQuery.pageSize"
        :total="flowTotal"
        layout="total, prev, pager, next, sizes"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadFlow"
      />
    </div>

    <!-- 单据页签 -->
    <div v-else class="table card">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="billNo" label="单据号" width="150" />
        <el-table-column prop="orderNo" label="关联订单号" width="150" />
        <el-table-column prop="customerName" label="客户" min-width="110" show-overflow-tooltip />
        <el-table-column label="金额（元）" width="118" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as SettlementBill).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="94">
          <template #default="{ row }">
            <span class="status-pill" :class="BILL_STATUS_CLASS[(row as SettlementBill).status]">
              <span class="dot" />{{ BILL_STATUS_LABELS[(row as SettlementBill).status] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="收付账户" min-width="135" show-overflow-tooltip>
          <template #default="{ row }">
            {{ (row as SettlementBill).bankName || '—' }}
            <span v-if="(row as SettlementBill).bankAccountNo" class="bank-no">
              （尾号 {{ (row as SettlementBill).bankAccountNo!.slice(-4) }}）
            </span>
          </template>
        </el-table-column>
        <el-table-column label="产品侧账户" min-width="145" show-overflow-tooltip>
          <template #default="{ row }">
            <template v-if="(row as SettlementBill).channelAccountNo">
              {{ (row as SettlementBill).channelBankName || '' }}
              <span class="bank-no">
                （尾号 {{ (row as SettlementBill).channelAccountNo!.slice(-4) }}
                · {{ (row as SettlementBill).channelAccountName || '' }}）
              </span>
            </template>
            <span v-else class="bank-no">未配置</span>
          </template>
        </el-table-column>
        <el-table-column label="划款通道" width="84">
          <template #default="{ row }">
            {{ (row as SettlementBill).channelName || '—' }}
          </template>
        </el-table-column>
        <el-table-column label="通道流水号" width="140">
          <template #default="{ row }">
            <span class="channel-txn">{{ (row as SettlementBill).channelTxnNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="confirmTime" label="确认时间" width="150" />
        <el-table-column label="操作" width="104">
          <template #default="{ row }">
            <template v-if="activeTab === TAB.PURCHASE">
              <el-button
                v-if="userStore.hasPerm('settle:confirm') && (row as SettlementBill).status === 'PENDING'"
                link
                type="primary"
                @click="onConfirmArrival(row as SettlementBill)"
              >
                确认到账
              </el-button>
            </template>
            <template v-else>
              <el-button
                v-if="userStore.hasPerm('settle:confirm') && (row as SettlementBill).status === 'PENDING'"
                link
                type="primary"
                @click="onTransfer(row as SettlementBill)"
              >
                执行划款
              </el-button>
              <el-button
                v-if="userStore.hasPerm('settle:confirm') && (row as SettlementBill).status === 'TRANSFERRED'"
                link
                type="success"
                @click="onPayoutArrival(row as SettlementBill)"
              >
                到账确认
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

    <!-- 登记银行流水 -->
    <el-dialog v-model="flowDialogVisible" title="登记银行流水" width="520px">
      <el-form :model="flowForm" label-width="110px">
        <el-form-item label="方向" required>
          <el-radio-group v-model="flowForm.direction">
            <el-radio :value="1">出金（专户划出返款）</el-radio>
            <el-radio :value="0">入金（缴款进募集户）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="银行流水号" required>
          <el-input v-model="flowForm.txnNo" maxlength="60" placeholder="银行网关流水号，全局唯一" />
        </el-form-item>
        <el-form-item label="金额（元）" required>
          <el-input-number v-model="flowForm.amount" :precision="2" :min="0.01" style="width: 200px" />
        </el-form-item>
        <el-form-item label="本方账户（产品侧）">
          <el-input v-model="flowForm.accountNo" maxlength="40" placeholder="募集户/产品专户账号，出金流水自动匹配键" />
        </el-form-item>
        <el-form-item label="对方账户（客户）">
          <el-input v-model="flowForm.counterAccountNo" maxlength="40" placeholder="客户银行账号" />
        </el-form-item>
        <el-form-item label="对方户名">
          <el-input v-model="flowForm.counterAccountName" maxlength="100" />
        </el-form-item>
        <el-form-item label="摘要">
          <el-input v-model="flowForm.summary" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
        <div class="flow-tip">
          出金流水登记后按「金额 + 本方账户」自动匹配「已划出」返款单，命中即确认到账；未命中转人工匹配。
        </div>
      </el-form>
      <template #footer>
        <el-button @click="flowDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="flowSaving" @click="saveFlow">登记</el-button>
      </template>
    </el-dialog>

    <!-- 人工匹配 -->
    <el-dialog :title="`人工匹配 · ${matchTxn?.txnNo || ''}`" width="680px" :model-value="matchDialogVisible" @update:model-value="matchDialogVisible = $event">
      <div class="match-txn-info">
        出金流水 ¥{{ fmtMoney(matchTxn?.amount) }} · 本方账户 {{ matchTxn?.accountNo || '—' }} · 对方
        {{ matchTxn?.counterAccountName || matchTxn?.counterAccountNo || '—' }}
      </div>
      <el-table
        :data="candidates"
        size="small"
        border
        highlight-current-row
        @current-change="(row: SettlementBill | null) => (selectedBillId = row?.id || '')"
      >
        <el-table-column prop="billNo" label="单据号" width="160" />
        <el-table-column prop="orderNo" label="关联订单号" width="160" />
        <el-table-column prop="customerName" label="客户" min-width="120" show-overflow-tooltip />
        <el-table-column label="金额（元）" width="110" align="right">
          <template #default="{ row }">
            <span class="num" :class="Number(row.amount) === Number(matchTxn?.amount) ? 'amount-hit' : ''">
              {{ fmtMoney(row.amount) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="产品专户" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            {{ row.channelBankName || '—' }}
            <span v-if="row.channelAccountNo" class="bank-no">（尾号 {{ row.channelAccountNo.slice(-4) }}）</span>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="candidates.length === 0" class="match-empty">暂无「已划出」待确认的返款单</div>
      <div class="flow-tip">
        仅可选择「已划出」状态的返款单，金额须与流水一致；选中即确认到账（单据/订单联动完成）。
      </div>
      <template #footer>
        <el-button @click="matchDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="matchSaving" @click="confirmMatch">确认匹配</el-button>
      </template>
    </el-dialog>

    <!-- 导入银行对账单（CSV） -->
    <el-dialog v-model="reconcileDialogVisible" title="导入三方银行对账单（CSV）并自动勾兑" width="660px">
      <el-form label-width="96px">
        <el-form-item label="对账日期">
          <el-date-picker
            v-model="reconcileForm.statementDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 180px"
          />
        </el-form-item>
        <el-form-item label="CSV 内容">
          <el-input
            v-model="reconcileForm.csvContent"
            type="textarea"
            :rows="8"
            placeholder="格式: txnNo,direction(0入金/1出金),amountFen,accountNo,counterAccountNo,counterAccountName,orderNo,summary"
          />
        </el-form-item>
      </el-form>
      <div class="flow-tip">
        系统将按「订单号 / 银行流水号 + 方向 + 金额（分）」自动勾兑清算单据及银行流水，对已匹配且待确认的单据自动完成确认，并标记金额差异、银行长款或系统长款。
      </div>
      <template #footer>
        <el-button @click="reconcileDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="reconcileSaving" @click="onImportReconcile">导入并自动勾兑</el-button>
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
.kpi-value.up {
  color: var(--up);
}
.kpi-value.down {
  color: var(--down);
}
.kpi-value.info {
  color: var(--blue-600);
}

.kpi-count {
  font-size: 12px;
  font-weight: 400;
  color: var(--text-3);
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

.type-tab.flow.active {
  background: var(--down);
  border-color: var(--down);
}

.flow-tip {
  background: var(--surface-2);
  color: var(--text-2);
  border: 1px solid var(--border);
  border-radius: var(--radius-s);
  padding: 7px 12px;
  font-size: 11.5px;
  margin: 4px 0 0;
}

.match-txn-info {
  background: var(--surface-2);
  border: 1px solid var(--border);
  border-radius: var(--radius-s);
  padding: 8px 12px;
  font-size: 12.5px;
  color: var(--text-1);
  margin-bottom: 10px;
}

.match-empty {
  text-align: center;
  color: var(--text-3);
  font-size: 12.5px;
  padding: 16px 0;
}

.amount-hit {
  color: var(--down);
  font-weight: 600;
}

.filter-row {
  display: flex;
  gap: 10px;
  align-items: center;
}

.bank-no {
  color: var(--text-3);
  font-size: 11.5px;
}

.channel-txn {
  font-size: 11.5px;
  color: var(--text-2);
  font-variant-numeric: tabular-nums;
}
</style>
