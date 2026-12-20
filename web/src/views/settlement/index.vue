<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { localToday } from '@/utils/date'
import {
  bounceAndReverseBill,
  confirmArrival,
  confirmPayoutArrival,
  createFlow,
  ensureBills,
  executeTransfer,
  executeWithhold,
  getBankReconcilePage,
  getBillPage,
  getBounceReversalPage,
  getFlowPage,
  getGatewayTxnPage,
  getSummary,
  importBankReconcile,
  listGatewayChannels,
  manualGatewayCallback,
  matchFlow,
  pollGatewayProcessing,
  probeGatewayChannel,
  resolveBankReconcile,
  retryBounceClawback,
  runBankReconcile,
  updateGatewayChannel,
  type BankGatewayChannelRow,
  type BankGatewayTxnRow,
  type BankReconcileRow,
  type BounceReversalRow,
  type FlowRow,
  type SettlementBill,
} from '@/api/settlement'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()

const TAB = { PURCHASE: 0, REDEEM: 1, FLOW: 2, RECONCILE: 3, GATEWAY: 4, BOUNCE: 5 }
const TAB_QUERY_MAP: Record<string, number> = {
  purchase: TAB.PURCHASE,
  redeem: TAB.REDEEM,
  flow: TAB.FLOW,
  reconcile: TAB.RECONCILE,
  gateway: TAB.GATEWAY,
  bounce: TAB.BOUNCE,
}
const TAB_TO_QUERY: Record<number, string> = {
  [TAB.PURCHASE]: 'purchase',
  [TAB.REDEEM]: 'redeem',
  [TAB.FLOW]: 'flow',
  [TAB.RECONCILE]: 'reconcile',
  [TAB.GATEWAY]: 'gateway',
  [TAB.BOUNCE]: 'bounce',
}
const route = useRoute()
const router = useRouter()
const activeTab = ref<number>(TAB_QUERY_MAP[String(route.query.tab || '')] ?? TAB.PURCHASE)
watch(activeTab, (val) => {
  const q = TAB_TO_QUERY[val]
  if (q && route.query.tab !== q) {
    router.replace({ query: { ...route.query, tab: q } })
  }
})

const PROVIDER_TYPE_LABELS: Record<string, string> = {
  MOCK: '本地模拟通道',
  OFFLINE_FLOW: '离线流水对账',
  HTTP_REST: '通用 HTTP 网关',
  CMB_H2H: '招行银企直连',
  ICBC_H2H: '工行银企直连',
  ALIPAY_ENT: '支付宝企业网关',
  UNIONPAY_VERIFY4: '银联四要素核验',
}
const SIGN_TYPE_LABELS: Record<string, string> = {
  NONE: '无签名',
  HMAC_SHA256: 'HMAC-SHA256',
  RSA_SHA256: 'RSA-SHA256',
  RSA2: 'RSA2',
  AES_GCM: 'AES-GCM',
}

const BILL_STATUS_LABELS: Record<string, string> = {
  PENDING: '待确认',
  PROCESSING: '受理中',
  ARRIVED: '已到账',
  TRANSFERRED: '已划出',
  COMPLETED: '已完成',
  BOUNCE_HOLD: '待追回挂起',
  CANCELLED: '已作废',
}
const BILL_STATUS_CLASS: Record<string, string> = {
  PENDING: 'info',
  PROCESSING: 'warn',
  ARRIVED: 'ok',
  TRANSFERRED: 'warn',
  COMPLETED: 'ok',
  BOUNCE_HOLD: 'down',
  CANCELLED: 'frozen',
}

const loading = ref(false)
const rows = ref<SettlementBill[]>([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, status: '', keyword: '' })

const summary = ref<Record<string, { count: number; amount: string }>>({})

function sumAgg(
  a?: { count: number; amount: string },
  b?: { count: number; amount: string },
): { count: number; amount: string } {
  const cnt = Number(a?.count || 0) + Number(b?.count || 0)
  const amt = (BigInt(a?.amount || '0') + BigInt(b?.amount || '0')).toString()
  return { count: cnt, amount: amt }
}

const kpis = computed(() => [
  {
    label: '待收缴款',
    value: summary.value.purchasePending,
    cls: 'gold',
  },
  {
    label: '累计已到账缴款',
    value: summary.value.purchaseArrived,
    cls: 'up',
  },
  {
    label: '待划返款',
    value: summary.value.redeemPending,
    cls: 'info',
  },
  {
    label: '已划出/已完成返款',
    value: sumAgg(summary.value.redeemTransferred, summary.value.redeemCompleted),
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
  } else if (tab === TAB.GATEWAY) {
    loadGateway()
  } else if (tab === TAB.BOUNCE) {
    loadBounces()
  } else {
    load()
  }
}

/* ---------- 资金网关动作与二阶段调度 ---------- */
const channels = ref<BankGatewayChannelRow[]>([])
async function ensureChannels() {
  if (channels.value.length) return
  channels.value = await listGatewayChannels()
}

const billGatewayVisible = ref(false)
const billGatewaySaving = ref(false)
const billGatewayMode = ref<'transfer' | 'withhold'>('transfer')
const billGatewayTarget = ref<SettlementBill | null>(null)
const billGatewayChannelCode = ref('mock')

async function openBillGatewayDialog(row: SettlementBill, mode: 'transfer' | 'withhold') {
  await ensureChannels()
  billGatewayMode.value = mode
  billGatewayTarget.value = row
  billGatewayChannelCode.value = 'mock'
  billGatewayVisible.value = true
}

async function submitBillGatewayAction() {
  if (!billGatewayTarget.value) return
  billGatewaySaving.value = true
  try {
    const ch = billGatewayChannelCode.value || undefined
    if (billGatewayMode.value === 'transfer') {
      await executeTransfer(billGatewayTarget.value.id, ch)
      ElMessage.success(ch === 'mock' ? '返款划款已执行' : '返款划款已提交网关受理')
    } else {
      await executeWithhold(billGatewayTarget.value.id, ch)
      ElMessage.success(ch === 'mock' ? '银行代扣并缴款确认成功' : '申购代扣已提交网关受理中（PROCESSING）')
    }
    billGatewayVisible.value = false
    await load()
  } finally {
    billGatewaySaving.value = false
  }
}

const gwLoading = ref(false)
const gwTxns = ref<BankGatewayTxnRow[]>([])
const gwTotal = ref(0)
const gwQuery = reactive({
  pageNo: 1,
  pageSize: 10,
  bizType: '',
  status: '',
  channelCode: '',
  keyword: '',
})

const GW_BIZ_LABELS: Record<string, string> = {
  BILL_PAYOUT: '返款划款',
  BILL_WITHHOLD: '申购代扣',
  CUSTOMER_RECHARGE: '客户充值',
  CUSTOMER_WITHDRAW: '客户提现',
}
const GW_STATUS_LABELS: Record<string, string> = {
  PREPARED: '待发送',
  PROCESSING: '受理中',
  SUCCESS: '成功',
  BOUNCED: '已退票',
  FAILED: '失败',
}
const GW_STATUS_TAG: Record<string, string> = {
  PREPARED: 'info',
  PROCESSING: 'warning',
  SUCCESS: 'success',
  BOUNCED: 'danger',
  FAILED: 'danger',
}

async function loadGateway() {
  gwLoading.value = true
  try {
    const [chList, txnPage] = await Promise.all([
      listGatewayChannels(),
      getGatewayTxnPage({
        pageNo: gwQuery.pageNo,
        pageSize: gwQuery.pageSize,
        bizType: gwQuery.bizType || undefined,
        status: gwQuery.status || undefined,
        channelCode: gwQuery.channelCode || undefined,
        keyword: gwQuery.keyword || undefined,
      }),
    ])
    channels.value = chList
    gwTxns.value = txnPage.list
    gwTotal.value = Number(txnPage.total)
  } finally {
    gwLoading.value = false
  }
}

async function onToggleChannelEnabled(ch: BankGatewayChannelRow) {
  const nextEnabled = ch.enabled === 1 ? 0 : 1
  await updateGatewayChannel({ channelCode: ch.channelCode, enabled: nextEnabled })
  ElMessage.success(`通道 ${ch.channelName} 已${nextEnabled === 1 ? '启用' : '停用'}`)
  await loadGateway()
}

async function promptInput(
  message: string,
  title: string,
  options?: Parameters<typeof ElMessageBox.prompt>[2],
): Promise<string | null> {
  try {
    const { value } = await ElMessageBox.prompt(message, title, options)
    return value ?? ''
  } catch (err) {
    if (err === 'cancel' || err === 'close') return null
    throw err
  }
}

async function confirmAction(
  message: string,
  title: string,
  options?: Parameters<typeof ElMessageBox.confirm>[2],
): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, options)
    return true
  } catch (err) {
    if (err === 'cancel' || err === 'close') return false
    throw err
  }
}

async function onEditChannelEndpoint(ch: BankGatewayChannelRow) {
  const value = await promptInput(
    `设置通道 ${ch.channelName}（${ch.channelCode}）外部网关基地址（例如 https://bank.example.com/api；留空则读取环境变量配置）`,
    '配置外部银行网关端点',
    { inputValue: ch.endpointUrl || '' },
  )
  if (value === null) return
  await updateGatewayChannel({ channelCode: ch.channelCode, endpointUrl: value.trim() || '' })
  ElMessage.success('通道端点已更新')
  await loadGateway()
}

async function onProbeChannel(ch: BankGatewayChannelRow) {
  const res = await probeGatewayChannel(ch.channelCode)
  ElMessage.success(
    `${res.channelCode} [${res.providerType}] 体检：适配器=${res.adapterRegistered ? 'OK' : '缺'}，端点=${res.endpointConfigured ? '已配' : '未配'}，签名=${res.signType}，KeyStore=${res.keyStoreConfigured ? (res.keyStoreValid ? '有效' : '异常') : '未配'}`,
  )
}

async function onEditChannelProtocol(ch: BankGatewayChannelRow) {
  const value = await promptInput(
    `选择或输入协议适配器类型（HTTP_REST / CMB_H2H / ICBC_H2H / ALIPAY_ENT / UNIONPAY_VERIFY4）`,
    `切换协议适配器 · ${ch.channelCode}`,
    { inputValue: ch.providerType || 'HTTP_REST' },
  )
  if (value === null) return
  const pt = value.trim().toUpperCase()
  if (!pt) return
  await updateGatewayChannel({ channelCode: ch.channelCode, providerType: pt })
  ElMessage.success(`通道 ${ch.channelCode} 已切换协议为 ${pt}`)
  await loadGateway()
}

const bounceLoading = ref(false)
const bounceRows = ref<BounceReversalRow[]>([])
const bounceTotal = ref(0)
const bounceQuery = reactive({ pageNo: 1, pageSize: 10, status: '', keyword: '' })

async function loadBounces() {
  bounceLoading.value = true
  try {
    const res = await getBounceReversalPage({
      pageNo: bounceQuery.pageNo,
      pageSize: bounceQuery.pageSize,
      status: bounceQuery.status || undefined,
      keyword: bounceQuery.keyword || undefined,
    })
    bounceRows.value = res.list
    bounceTotal.value = Number(res.total)
  } finally {
    bounceLoading.value = false
  }
}

async function onBounceReverse(row: SettlementBill) {
  const value = await promptInput(
    `将对返款单 ${row.billNo}（当前状态：${BILL_STATUS_LABELS[row.status] || row.status}）执行退票冲正：自动生成银行回流流水并回冲已入账客户资金与订单状态。请输入退票原因：`,
    '跨日/已出账退票自动冲正',
    { inputValue: '银行退票：收款账户户名或状态异常' },
  )
  if (value === null) return
  const rev = await bounceAndReverseBill(row.id, value.trim() || '银行退票冲正')
  ElMessage.success(`退票冲正完成：凭证号 ${rev.reversalNo}（${rev.status}）`)
  await load()
}

async function onRetryClawback(row: BounceReversalRow) {
  if (!(await confirmAction(`确认再次尝试扣回单据 ${row.billNo} 的客户退票款 ¥${fmtMoney(row.amount)}？`, '重试退票追回', {
    type: 'warning',
  }))) return
  const updated = await retryBounceClawback(row.id)
  ElMessage.success(`退票追回完成：凭证 ${updated.reversalNo} 已平账`)
  await loadBounces()
}

async function onPollGateway() {
  const res = await pollGatewayProcessing(gwQuery.channelCode || undefined)
  ElMessage.success(
    `主动查证完成：扫描 ${res.polled} 笔，成功 ${res.settledSuccess}，退票 ${res.settledBounced}，仍在途 ${res.stillProcessing}`,
  )
  await loadGateway()
}

async function onManualCallback(row: BankGatewayTxnRow, status: 'SUCCESS' | 'BOUNCED') {
  let failReason: string | undefined
  if (status === 'BOUNCED') {
    const value = await promptInput('请输入银行退票原因：', `模拟退票 · ${row.gatewayTxnNo}`, {
      inputValue: '行内退票：收款账户户名与账号不符',
    })
    if (value === null) return
    failReason = value.trim() || '银行退票回退'
  } else {
    if (!(await confirmAction(`确认模拟网关流水 ${row.gatewayTxnNo} 异步到账成功？`, '模拟异步到账', {
      type: 'success',
    }))) return
  }
  await manualGatewayCallback({ gatewayTxnNo: row.gatewayTxnNo, status, failReason })
  ElMessage.success(status === 'SUCCESS' ? '已推进为成功到账' : '已执行退票回退')
  await loadGateway()
}

/* ---------- 确认动作 ---------- */
async function onConfirmArrival(row: SettlementBill) {
  if (!(await confirmAction(
    `确认缴款单 ${row.billNo} 到账？到账后申购订单 ${row.orderNo} 将推进为「已缴款」。`,
    '确认到账',
    { type: 'warning' },
  ))) return
  await confirmArrival(row.id)
  ElMessage.success('缴款已确认到账')
  await load()
}

async function onTransfer(row: SettlementBill) {
  await openBillGatewayDialog(row, 'transfer')
}

async function onPayoutArrival(row: SettlementBill) {
  if (!(await confirmAction(
    `确认返款单 ${row.billNo} 到账？到账后赎回订单 ${row.orderNo} 将推进为「已完成」。`,
    '到账确认',
    { type: 'warning' },
  ))) return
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
  statementDate: localToday(),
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
  statementDate: localToday(),
  csvContent: 'txnNo,direction,amountFen,ourAccountNo,counterAccountNo,counterAccountName,summary,txnTime\n',
})

function openReconcileImport() {
  reconcileForm.statementDate = reconcileQuery.statementDate || localToday()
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
  const value = await promptInput(
    `确认对账差异「${row.batchNo} / ${row.bankTxnNo || row.billNo || ''}」已线下查明并人工核销？请输入核销说明：`,
    '人工核销平账',
    { inputPlaceholder: '如：银行隔日入账已人工核实' },
  )
  if (value === null) return
  await resolveBankReconcile({ id: row.id, remark: value.trim() || '人工核销平账' })
  ElMessage.success('已核销平账')
  await loadReconcile()
}

onMounted(() => {
  const t = String(route.query.tab || '')
  if (t && TAB_QUERY_MAP[t] !== undefined) {
    switchTab(TAB_QUERY_MAP[t])
  } else {
    load()
  }
})

watch(
  () => route.query.tab,
  (val) => {
    const t = String(val || '')
    if (t && TAB_QUERY_MAP[t] !== undefined) {
      switchTab(TAB_QUERY_MAP[t])
    }
  },
)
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
          返款单（赎回/分红/清盘退款）
        </button>
        <button class="type-tab flow" :class="{ active: activeTab === TAB.FLOW }" @click="switchTab(TAB.FLOW)">
          银行流水
        </button>
        <button class="type-tab flow" :class="{ active: activeTab === TAB.RECONCILE }" @click="switchTab(TAB.RECONCILE)">
          三方对账单
        </button>
        <button class="type-tab gateway" :class="{ active: activeTab === TAB.GATEWAY }" @click="switchTab(TAB.GATEWAY)">
          资金网关
        </button>
        <button class="type-tab redeem" :class="{ active: activeTab === TAB.BOUNCE }" @click="switchTab(TAB.BOUNCE)">
          退票冲正凭证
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
      <div v-else-if="activeTab === TAB.GATEWAY" class="filter-row">
        <el-input
          v-model="gwQuery.keyword"
          placeholder="网关流水号 / 单据或账户 / 外部流水号"
          clearable
          style="width: 250px"
          @keyup.enter="loadGateway"
        />
        <el-select v-model="gwQuery.bizType" placeholder="业务类型" clearable style="width: 120px">
          <el-option v-for="(label, k) in GW_BIZ_LABELS" :key="k" :label="label" :value="k" />
        </el-select>
        <el-select v-model="gwQuery.status" placeholder="状态" clearable style="width: 110px">
          <el-option v-for="(label, k) in GW_STATUS_LABELS" :key="k" :label="label" :value="k" />
        </el-select>
        <el-button type="primary" @click="loadGateway">查询</el-button>
        <el-button v-if="userStore.hasPerm('settle:confirm')" type="warning" plain @click="onPollGateway">
          主动查证在途
        </el-button>
      </div>
      <div v-else-if="activeTab === TAB.BOUNCE" class="filter-row">
        <el-input
          v-model="bounceQuery.keyword"
          placeholder="凭证号 / 清算单号 / 订单号 / 客户"
          clearable
          style="width: 250px"
          @keyup.enter="loadBounces"
        />
        <el-select v-model="bounceQuery.status" placeholder="冲正状态" clearable style="width: 140px">
          <el-option label="已全自动冲正" value="COMPLETED" />
          <el-option label="待追回余额" value="CLAWBACK_PENDING" />
        </el-select>
        <el-button type="primary" @click="loadBounces">查询</el-button>
      </div>
    </div>

    <!-- 跨日退票冲正凭证页签 -->
    <div v-if="activeTab === TAB.BOUNCE" class="table card">
      <el-table v-loading="bounceLoading" :data="bounceRows" stripe>
        <el-table-column prop="reversalNo" label="冲正凭证号" width="160" />
        <el-table-column prop="billNo" label="原清算单据" width="155" />
        <el-table-column prop="orderNo" label="关联订单号" width="155" show-overflow-tooltip />
        <el-table-column prop="customerName" label="客户/收款方" min-width="110" show-overflow-tooltip />
        <el-table-column label="金额（元）" width="110" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as BounceReversalRow).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="退票前/跨日" width="145">
          <template #default="{ row }">
            {{ (row as BounceReversalRow).origBillStatus }}
            <el-tag :type="(row as BounceReversalRow).crossDayFlag === 1 ? 'danger' : 'warning'" size="small" style="margin-left: 4px">
              {{ (row as BounceReversalRow).crossDayFlag === 1 ? '跨日/终态' : '未终态' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="origBankTxnNo" label="原银行出账流水" width="155" show-overflow-tooltip />
        <el-table-column prop="reversalBankTxnNo" label="银行冲正回流" width="165" show-overflow-tooltip />
        <el-table-column prop="fundReversalTxnNo" label="客户资金回冲" width="155" show-overflow-tooltip />
        <el-table-column label="状态" width="118" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as BounceReversalRow).status === 'COMPLETED' ? 'success' : 'danger'" size="small">
              {{ (row as BounceReversalRow).status === 'COMPLETED' ? '已自动冲正' : '待追回余额' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="bounceReason" label="退票原因" min-width="150" show-overflow-tooltip />
        <el-table-column prop="bounceTime" label="冲正时间" width="155" />
        <el-table-column label="操作" width="100" fixed="right" align="center">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('settle:bounce:reverse') && (row as BounceReversalRow).status === 'CLAWBACK_PENDING'"
              link
              type="danger"
              size="small"
              @click="onRetryClawback(row as BounceReversalRow)"
            >
              重试追回
            </el-button>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="bounceQuery.pageNo"
        v-model:page-size="bounceQuery.pageSize"
        :total="bounceTotal"
        layout="total, prev, pager, next, sizes"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadBounces"
      />
    </div>

    <!-- 资金网关（多银行通道路由与二阶段流水）页签 -->
    <div v-else-if="activeTab === TAB.GATEWAY" class="table card">
      <div style="font-size: 13px; font-weight: 600; margin-bottom: 8px; color: var(--text-1)">
        多银行资金网关通道（同步 / 异步二阶段 / 流水核销）
      </div>
      <el-table :data="channels" size="small" border style="margin-bottom: 16px">
        <el-table-column prop="channelCode" label="通道编码" width="115" show-overflow-tooltip />
        <el-table-column prop="channelName" label="通道名称" min-width="140" show-overflow-tooltip />
        <el-table-column label="协议适配器" width="130" show-overflow-tooltip>
          <template #default="{ row }">
            {{ PROVIDER_TYPE_LABELS[(row as BankGatewayChannelRow).providerType] || (row as BankGatewayChannelRow).providerType }}
          </template>
        </el-table-column>
        <el-table-column label="模式" width="96" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as BankGatewayChannelRow).asyncMode === 1 ? 'warning' : 'success'" size="small">
              {{ (row as BankGatewayChannelRow).asyncMode === 1 ? '异步二阶段' : '同步即时' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="签名" width="104" show-overflow-tooltip>
          <template #default="{ row }">
            {{ SIGN_TYPE_LABELS[(row as BankGatewayChannelRow).signType] || (row as BankGatewayChannelRow).signType }}
          </template>
        </el-table-column>
        <el-table-column label="外部端点" min-width="120" show-overflow-tooltip>
          <template #default="{ row }">
            {{ (row as BankGatewayChannelRow).endpointUrl || '（本地适配/环境变量）' }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="68" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as BankGatewayChannelRow).enabled === 1 ? 'success' : 'info'" size="small">
              {{ (row as BankGatewayChannelRow).enabled === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="210" fixed="right" align="center">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('settle:gateway:config')"
              link
              type="primary"
              size="small"
              @click="onToggleChannelEnabled(row as BankGatewayChannelRow)"
            >
              {{ (row as BankGatewayChannelRow).enabled === 1 ? '停用' : '启用' }}
            </el-button>
            <el-button
              v-if="
                userStore.hasPerm('settle:gateway:config') &&
                  !['MOCK', 'OFFLINE_FLOW'].includes((row as BankGatewayChannelRow).providerType)
              "
              link
              type="warning"
              size="small"
              @click="onEditChannelEndpoint(row as BankGatewayChannelRow)"
            >
              配端点
            </el-button>
            <el-button
              v-if="
                userStore.hasPerm('settle:gateway:config') &&
                  !['MOCK', 'OFFLINE_FLOW'].includes((row as BankGatewayChannelRow).providerType)
              "
              link
              type="info"
              size="small"
              @click="onEditChannelProtocol(row as BankGatewayChannelRow)"
            >
              换协议
            </el-button>
            <el-button
              v-if="userStore.hasPerm('settle:gateway:config')"
              link
              type="success"
              size="small"
              @click="onProbeChannel(row as BankGatewayChannelRow)"
            >
              体检
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div style="font-size: 13px; font-weight: 600; margin-bottom: 8px; color: var(--text-1)">
        资金网关交易流水台账
      </div>
      <el-table v-loading="gwLoading" :data="gwTxns" stripe>
        <el-table-column prop="gatewayTxnNo" label="网关流水号" width="160" />
        <el-table-column label="业务类型" width="94">
          <template #default="{ row }">
            {{ GW_BIZ_LABELS[(row as BankGatewayTxnRow).bizType] || (row as BankGatewayTxnRow).bizType }}
          </template>
        </el-table-column>
        <el-table-column prop="refNo" label="关联单据/账户" width="150" show-overflow-tooltip />
        <el-table-column prop="customerName" label="客户" width="110" show-overflow-tooltip />
        <el-table-column prop="channelCode" label="通道" width="115" />
        <el-table-column label="金额（元）" width="112" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as BankGatewayTxnRow).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="(GW_STATUS_TAG[(row as BankGatewayTxnRow).status] || 'info') as any" size="small">
              {{ GW_STATUS_LABELS[(row as BankGatewayTxnRow).status] || (row as BankGatewayTxnRow).status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="failReason" label="退票 / 失败原因" min-width="150" show-overflow-tooltip />
        <el-table-column prop="submittedTime" label="受理时间" width="160" />
        <el-table-column label="操作" width="165" fixed="right">
          <template #default="{ row }">
            <template
              v-if="
                userStore.hasPerm('settle:confirm') &&
                  (row as BankGatewayTxnRow).status === 'PROCESSING' &&
                  ['mock-async', 'offline-flow'].includes((row as BankGatewayTxnRow).channelCode)
              "
            >
              <el-button link type="success" size="small" @click="onManualCallback(row as BankGatewayTxnRow, 'SUCCESS')">
                模拟到账
              </el-button>
              <el-button link type="danger" size="small" @click="onManualCallback(row as BankGatewayTxnRow, 'BOUNCED')">
                模拟退票
              </el-button>
            </template>
            <span v-else>—</span>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="gwQuery.pageNo"
        v-model:page-size="gwQuery.pageSize"
        :total="gwTotal"
        layout="total, prev, pager, next, sizes"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadGateway"
      />
    </div>

    <!-- 三方对账单页签 -->
    <div v-else-if="activeTab === TAB.RECONCILE" class="table card">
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
        <el-table-column label="状态" width="128">
          <template #default="{ row }">
            <span class="status-pill" :class="BILL_STATUS_CLASS[(row as SettlementBill).status]">
              <span class="dot" />{{ BILL_STATUS_LABELS[(row as SettlementBill).status] || (row as SettlementBill).status }}
            </span>
            <el-tooltip v-if="(row as SettlementBill).failReason" :content="(row as SettlementBill).failReason" placement="top">
              <el-tag type="danger" size="small" style="margin-left: 4px">退票</el-tag>
            </el-tooltip>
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
        <el-table-column label="操作" width="165">
          <template #default="{ row }">
            <template v-if="activeTab === TAB.PURCHASE">
              <el-button
                v-if="
                  userStore.hasPerm('settle:confirm') &&
                    ['PENDING', 'PROCESSING'].includes((row as SettlementBill).status)
                "
                link
                type="primary"
                @click="onConfirmArrival(row as SettlementBill)"
              >
                确认到账
              </el-button>
              <el-button
                v-if="userStore.hasPerm('settle:confirm') && (row as SettlementBill).status === 'PENDING'"
                link
                type="warning"
                @click="openBillGatewayDialog(row as SettlementBill, 'withhold')"
              >
                网关代扣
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
                v-if="
                  userStore.hasPerm('settle:confirm') &&
                    ['TRANSFERRED', 'PROCESSING'].includes((row as SettlementBill).status)
                "
                link
                type="success"
                @click="onPayoutArrival(row as SettlementBill)"
              >
                到账确认
              </el-button>
              <el-button
                v-if="
                  userStore.hasPerm('settle:bounce:reverse') &&
                    ['PROCESSING', 'TRANSFERRED', 'COMPLETED'].includes((row as SettlementBill).status)
                "
                link
                type="danger"
                @click="onBounceReverse(row as SettlementBill)"
              >
                退票冲正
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
            placeholder="格式: txnNo,direction(0入金/1出金),amountFen,ourAccountNo,counterAccountNo,counterAccountName,summary,txnTime(可选ISO时间)"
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

    <!-- 选择资金网关通道发起划款 / 代扣 -->
    <el-dialog
      v-model="billGatewayVisible"
      :title="`${billGatewayMode === 'transfer' ? '选择网关通道执行返款划款' : '选择网关通道发起银行代扣'} · ${billGatewayTarget?.billNo || ''}`"
      width="480px"
    >
      <div class="match-txn-info">
        客户 {{ billGatewayTarget?.customerName }} · 金额 ¥{{ fmtMoney(billGatewayTarget?.amount) }} · 收付行
        {{ billGatewayTarget?.bankName || '—' }}（尾号 {{ billGatewayTarget?.bankAccountNo?.slice(-4) || '****' }}）
      </div>
      <el-form label-width="96px">
        <el-form-item label="网关通道">
          <el-select v-model="billGatewayChannelCode" style="width: 100%">
            <el-option
              v-for="ch in channels.filter((c) => c.enabled === 1)"
              :key="ch.channelCode"
              :label="`${ch.channelName}（${ch.asyncMode === 1 ? '异步PROCESSING' : '同步即时'}）`"
              :value="ch.channelCode"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <div class="flow-tip">
        异步通道受理后单据进入「受理中 PROCESSING」，待外部银行签名 Webhook、主动查证或导入银行流水/CSV 对账单后完成或退票回退 PENDING。
      </div>
      <template #footer>
        <el-button @click="billGatewayVisible = false">取消</el-button>
        <el-button type="primary" :loading="billGatewaySaving" @click="submitBillGatewayAction">确认提交</el-button>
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

.type-tab.gateway.active {
  background: #0f766e;
  border-color: #0f766e;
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
