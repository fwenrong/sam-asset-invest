<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { fenToYuan } from '@/utils/money'
import {
  ackAlert,
  getAlertPage,
  getAlertRules,
  getFundAnomaliesPage,
  getIntradayOverview,
  handleFundAnomaly,
  resolveAlert,
  saveAlertRule,
  scanFundAnomalies,
  testAlertWebhook,
  triggerMonitorScan,
  type AlertRecordRow,
  type AlertRuleRow,
  type FundAnomalyRow,
} from '@/api/monitor'
import {
  getRecentRealtimeEvents,
  subscribeRealtimeSse,
  type RealtimeEventRow,
  type SseSubscription,
} from '@/api/realtime'

const userStore = useUserStore()
const router = useRouter()
const route = useRoute()

const MONITOR_TABS: Record<string, 'anomalies' | 'fundAnomalies' | 'alerts' | 'rules' | 'stream'> = {
  anomalies: 'anomalies',
  fundAnomalies: 'fundAnomalies',
  alerts: 'alerts',
  rules: 'rules',
  stream: 'stream',
}

function applyRouteTab() {
  const t = String(route.query.tab || '')
  if (t && MONITOR_TABS[t]) {
    activeTab.value = MONITOR_TABS[t]
  }
}

watch(() => route.query.tab, applyRouteTab)

const RULE_CATEGORY_LABELS: Record<string, string> = {
  GATEWAY_STUCK: '网关滞留',
  GATEWAY_FAIL: '网关退票/失败',
  RECONCILE_DIFF: '对账差异',
  NAV_MISSING: '缺失净值',
  APPROVAL_BACKLOG: '复核积压',
  RISK_BLOCK: '风控拦截',
  FUND_ANOMALY: '资金账户异常',
}
const SEVERITY_LABELS: Record<string, string> = {
  CRITICAL: '严重',
  WARN: '警告',
  INFO: '提示',
}
const ALERT_STATUS_LABELS: Record<string, string> = {
  OPEN: '待处理',
  ACKED: '已认领',
  RESOLVED: '已闭环',
}

const activeTab = ref<'anomalies' | 'fundAnomalies' | 'alerts' | 'rules' | 'stream'>(
  MONITOR_TABS[String(route.query.tab || '')] ?? 'anomalies',
)
watch(activeTab, (val) => {
  if (route.query.tab !== val) {
    router.replace({ query: { ...route.query, tab: val } })
  }
})
const loading = ref(false)
const scanning = ref(false)
const sseConnected = ref(false)
const cursorId = ref<number>(0)

const summary = ref<Record<string, any>>({})
const stuckGatewayTxns = ref<any[]>([])
const failedGatewayTxns = ref<any[]>([])
const openReconcileDiffs = ref<any[]>([])
const unpaidOrderWarns = ref<any[]>([])
const coolingOrders = ref<any[]>([])
const missingNavProducts = ref<any[]>([])
const riskBlocksToday = ref<any[]>([])
const pendingApprovals = ref<any[]>([])

const alerts = ref<AlertRecordRow[]>([])
const alertTotal = ref(0)
const alertQuery = reactive({ status: '', severity: '', pageNo: 1, pageSize: 10 })

const rules = ref<AlertRuleRow[]>([])
const fundAnomalies = ref<FundAnomalyRow[]>([])
const fundAnomalyTotal = ref(0)
const fundAnomalyQuery = reactive({ anomalyType: '', status: '', severity: '', pageNo: 1, pageSize: 10 })
const ruleDialogVisible = ref(false)
const ruleForm = ref({
  id: '',
  ruleCode: '',
  ruleName: '',
  severity: 'WARN',
  thresholdVal: 1,
  cooldownMinutes: 15,
  webhookUrl: '',
  enabled: 1,
})

const liveEvents = ref<RealtimeEventRow[]>([])
let sseSub: SseSubscription | null = null

async function loadOverview() {
  loading.value = true
  try {
    const res = await getIntradayOverview()
    summary.value = res.summary || {}
    stuckGatewayTxns.value = res.stuckGatewayTxns || []
    failedGatewayTxns.value = res.failedGatewayTxns || []
    openReconcileDiffs.value = res.openReconcileDiffs || []
    unpaidOrderWarns.value = res.unpaidOrderWarns || []
    coolingOrders.value = res.coolingOrders || []
    missingNavProducts.value = res.missingNavProducts || []
    riskBlocksToday.value = res.riskBlocksToday || []
    pendingApprovals.value = res.pendingApprovals || []
  } finally {
    loading.value = false
  }
}

async function loadAlerts() {
  const res = await getAlertPage({
    status: alertQuery.status || undefined,
    severity: alertQuery.severity || undefined,
    pageNo: alertQuery.pageNo,
    pageSize: alertQuery.pageSize,
  })
  alerts.value = res.list
  alertTotal.value = Number(res.total)
}

async function loadRules() {
  rules.value = await getAlertRules()
}

async function loadFundAnomalies() {
  const res = await getFundAnomaliesPage({
    anomalyType: fundAnomalyQuery.anomalyType || undefined,
    status: fundAnomalyQuery.status || undefined,
    severity: fundAnomalyQuery.severity || undefined,
    pageNo: fundAnomalyQuery.pageNo,
    pageSize: fundAnomalyQuery.pageSize,
  })
  fundAnomalies.value = res.list
  fundAnomalyTotal.value = Number(res.total)
}

async function onScanFundAnomalies() {
  const res = await scanFundAnomalies()
  ElMessage.success(`资金异常扫描完成：排查 ${res.scannedAccounts ?? 0} 个账户，新增 ${res.newAnomalies ?? 0} 条异常`)
  await Promise.all([loadFundAnomalies(), loadOverview(), loadAlerts()])
}

async function onHandleFundAnomaly(row: FundAnomalyRow, targetStatus: string, escalateToAml: boolean) {
  const title = escalateToAml ? `确认可疑并转AML报送 · ${row.anomalyNo}` : `核查处置 · ${row.anomalyNo}`
  const { value } = await ElMessageBox.prompt('请输入核查说明', title, {
    inputPlaceholder: escalateToAml ? '如：确认资金快进快出/拆分特征，提交人行 STR' : '核查结论说明',
  })
  await handleFundAnomaly(row.id, { targetStatus, handleRemark: value, escalateToAml })
  ElMessage.success(escalateToAml ? '已确认可疑并生成 AML STR 报送记录' : '异常处理状态已更新')
  await Promise.all([loadFundAnomalies(), loadOverview()])
}

async function loadRecentStream() {
  const res = await getRecentRealtimeEvents(undefined, 30)
  cursorId.value = Number(res.cursorId || 0)
  liveEvents.value = res.events || []
  startSse()
}

function startSse() {
  sseSub?.close()
  sseSub = subscribeRealtimeSse({
    afterId: cursorId.value,
    onConnected(c) {
      cursorId.value = c
    },
    onStatusChange(ok) {
      sseConnected.value = ok
    },
    onEvent(ev) {
      cursorId.value = Math.max(cursorId.value, Number(ev.id || 0))
      if (!liveEvents.value.some((x) => String(x.id) === String(ev.id))) {
        liveEvents.value = [ev, ...liveEvents.value].slice(0, 60)
      }
      if (ev.topic === 'ALERT' || ev.topic === 'RISK' || ev.topic === 'SETTLE') {
        loadOverview().catch(() => {})
        loadAlerts().catch(() => {})
      }
    },
  })
}

async function onScanNow() {
  scanning.value = true
  try {
    const res = await triggerMonitorScan()
    ElMessage.success(`盘中规则扫描完成：检查 ${res.scannedRules} 条规则，触发 ${res.triggeredOrActiveAlerts} 项告警`)
    await Promise.all([loadOverview(), loadAlerts()])
  } finally {
    scanning.value = false
  }
}

async function onAck(row: any) {
  await ackAlert(row.id)
  ElMessage.success(`告警 ${row.alertNo} 已认领`)
  await Promise.all([loadAlerts(), loadOverview()])
}

async function onResolve(row: any) {
  const { value } = await ElMessageBox.prompt('请输入闭环处置说明', `闭环告警 ${row.alertNo}`, {
    inputPlaceholder: '如：已核销银行流水 / 已补充今日净值',
  })
  await resolveAlert(row.id, value)
  ElMessage.success(`告警 ${row.alertNo} 已闭环`)
  await Promise.all([loadAlerts(), loadOverview()])
}

function openRuleEdit(row: any) {
  ruleForm.value = {
    id: row.id,
    ruleCode: row.ruleCode,
    ruleName: row.ruleName,
    severity: row.severity || 'WARN',
    thresholdVal: Number(row.thresholdVal || 1),
    cooldownMinutes: Number(row.cooldownMinutes || 15),
    webhookUrl: row.webhookUrl || '',
    enabled: Number(row.enabled ?? 1),
  }
  ruleDialogVisible.value = true
}

async function onSaveRule() {
  await saveAlertRule({ ...ruleForm.value })
  ElMessage.success('告警规则已保存')
  ruleDialogVisible.value = false
  await loadRules()
}

async function onTestWebhook(row: any) {
  const res = await testAlertWebhook(row.id)
  if (res.ok) {
    ElMessage.success(`Webhook 签名推送成功：${res.message}`)
  } else {
    ElMessage.warning(`Webhook 投递失败：${res.message}`)
  }
}

onMounted(async () => {
  applyRouteTab()
  await Promise.all([loadOverview(), loadFundAnomalies(), loadAlerts(), loadRules(), loadRecentStream()])
})

onBeforeUnmount(() => {
  sseSub?.close()
})
</script>

<template>
  <div class="monitor-page">
    <div class="card head-bar">
      <div>
        <div class="head-title">盘中异常监控台 & 实时事件流</div>
        <div class="head-sub mono">
          监控日 {{ summary.bizDate || '-' }} · {{ summary.tradingDay ? '开市交易中' : '休市日' }} ·
          SSE 长连接：
          <el-tag :type="sseConnected ? 'success' : 'warning'" size="small">
            {{ sseConnected ? `已连接（游标 #${cursorId}）` : '重连/补拉中' }}
          </el-tag>
        </div>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="loadOverview">刷新盘中数据</el-button>
        <el-button
          v-if="userStore.hasPerm('monitor:alert:manage')"
          type="primary"
          :loading="scanning"
          @click="onScanNow"
        >
          立即扫描触发告警
        </el-button>
      </div>
    </div>

    <div class="kpi-grid">
      <div class="card kpi danger">
        <div class="kpi-label">未闭环严重告警</div>
        <div class="kpi-val">{{ summary.criticalAlertCount ?? 0 }} / {{ summary.openAlertCount ?? 0 }}</div>
      </div>
      <div class="card kpi warn">
        <div class="kpi-label">网关卡单 / 退票失败</div>
        <div class="kpi-val">{{ summary.stuckGatewayCount ?? 0 }} / {{ summary.failedGatewayTodayCount ?? 0 }}</div>
      </div>
      <div class="card kpi warn">
        <div class="kpi-label">待核销对账差异</div>
        <div class="kpi-val">{{ summary.openReconcileDiffCount ?? 0 }}</div>
      </div>
      <div class="card kpi info">
        <div class="kpi-label">交易日缺失净值产品</div>
        <div class="kpi-val">{{ summary.missingNavCount ?? 0 }}</div>
      </div>
      <div class="card kpi danger">
        <div class="kpi-label">今日风控/黑名单拦截</div>
        <div class="kpi-val">{{ summary.riskBlockTodayCount ?? 0 }}</div>
      </div>
      <div class="card kpi info">
        <div class="kpi-label">待双人复核工单</div>
        <div class="kpi-val">{{ summary.pendingApprovalCount ?? 0 }}</div>
      </div>
      <div class="card kpi danger">
        <div class="kpi-label">资金账户异常监控</div>
        <div class="kpi-val">{{ summary.fundAnomalyCount ?? 0 }}</div>
      </div>
    </div>

    <div class="card" style="padding: 14px 16px">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="盘中异常明细" name="anomalies">
          <div class="section-grid">
            <div>
              <div class="sec-title">网关卡单与退票失败（{{ stuckGatewayTxns.length + failedGatewayTxns.length }}）</div>
              <el-table :data="[...stuckGatewayTxns, ...failedGatewayTxns]" size="small" max-height="260" stripe>
                <el-table-column prop="gatewayTxnNo" label="网关流水" width="155" />
                <el-table-column prop="channelCode" label="通道" width="100" />
                <el-table-column prop="status" label="状态" width="100" />
                <el-table-column label="金额(元)" width="110" align="right">
                  <template #default="{ row }">{{ fenToYuan(row.amount) }}</template>
                </el-table-column>
                <el-table-column prop="failReason" label="原因/备注" show-overflow-tooltip />
              </el-table>
            </div>
            <div>
              <div class="sec-title">未核销对账差异（{{ openReconcileDiffs.length }}）</div>
              <el-table :data="openReconcileDiffs" size="small" max-height="260" stripe>
                <el-table-column prop="batchNo" label="对账批次" width="150" />
                <el-table-column prop="matchStatus" label="差异类型" width="130" />
                <el-table-column prop="bankTxnNo" label="银行流水" width="130" show-overflow-tooltip />
                <el-table-column prop="billNo" label="关联单据" width="130" />
                <el-table-column prop="summary" label="摘要" show-overflow-tooltip />
              </el-table>
            </div>
            <div>
              <div class="sec-title">今日交易风控与黑名单拦截（{{ riskBlocksToday.length }}）</div>
              <el-table :data="riskBlocksToday" size="small" max-height="260" stripe>
                <el-table-column prop="evidenceNo" label="证据编号" width="160" />
                <el-table-column prop="customerName" label="客户" width="120" />
                <el-table-column prop="productCode" label="产品" width="90" />
                <el-table-column label="黑名单" width="75" align="center">
                  <template #default="{ row }">
                    <el-tag :type="row.blacklistHit === 1 ? 'danger' : 'warning'" size="small">
                      {{ row.blacklistHit === 1 ? '命中' : '规则' }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="hitReason" label="拦截原因" show-overflow-tooltip />
              </el-table>
            </div>
            <div>
              <div class="sec-title">缺失今日净值产品 & 待复核工单（{{ missingNavProducts.length + pendingApprovals.length }}）</div>
              <el-table :data="missingNavProducts" size="small" max-height="130" stripe style="margin-bottom: 10px">
                <el-table-column prop="productCode" label="缺失净值代码" width="110" />
                <el-table-column prop="name" label="产品名称" show-overflow-tooltip />
                <el-table-column prop="orgCode" label="机构" width="80" />
              </el-table>
              <el-table :data="pendingApprovals" size="small" max-height="130" stripe>
                <el-table-column prop="requestNo" label="复核单号" width="140" />
                <el-table-column prop="actionType" label="高风险动作" width="150" />
                <el-table-column prop="bizTitle" label="摘要" show-overflow-tooltip />
              </el-table>
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane :label="`资金账户异常 (${summary.fundAnomalyCount ?? 0})`" name="fundAnomalies">
          <div style="display: flex; gap: 8px; margin-bottom: 12px; flex-wrap: wrap">
            <el-select v-model="fundAnomalyQuery.anomalyType" placeholder="异常类型" clearable style="width: 170px" @change="loadFundAnomalies">
              <el-option label="快进快出 FAST_IN_OUT" value="FAST_IN_OUT" />
              <el-option label="拆单规避 STRUCTURED_SPLIT" value="STRUCTURED_SPLIT" />
              <el-option label="睡眠户激活 DORMANT_REACTIVATED" value="DORMANT_REACTIVATED" />
              <el-option label="高频认证失败 FREQ_VERIFY_FAIL" value="FREQ_VERIFY_FAIL" />
              <el-option label="超额冻结/透支 OVERFREEZE_OR_SPIKE" value="OVERFREEZE_OR_SPIKE" />
            </el-select>
            <el-select v-model="fundAnomalyQuery.status" placeholder="状态" clearable style="width: 140px" @change="loadFundAnomalies">
              <el-option label="待核查 OPEN" value="OPEN" />
              <el-option label="核查中 INVESTIGATING" value="INVESTIGATING" />
              <el-option label="已转可疑 CONFIRMED_SUSPICIOUS" value="CONFIRMED_SUSPICIOUS" />
              <el-option label="已排除 DISMISSED" value="DISMISSED" />
            </el-select>
            <el-button @click="loadFundAnomalies">查询</el-button>
            <el-button v-if="userStore.hasPerm('monitor:alert:manage')" type="primary" @click="onScanFundAnomalies">
              扫描资金异常
            </el-button>
          </div>
          <el-table :data="fundAnomalies" stripe>
            <el-table-column prop="anomalyNo" label="异常编号" width="132" show-overflow-tooltip />
            <el-table-column prop="bookCode" label="账套" width="76" show-overflow-tooltip />
            <el-table-column prop="customerName" label="客户" width="84" show-overflow-tooltip />
            <el-table-column prop="accountNo" label="资金账号" width="118" show-overflow-tooltip />
            <el-table-column prop="anomalyType" label="特征类型" width="120" show-overflow-tooltip />
            <el-table-column label="金额(元)" width="96" align="right">
              <template #default="{ row }">{{ fenToYuan(row.triggerAmountFen) }}</template>
            </el-table-column>
            <el-table-column prop="status" label="处置状态" width="105" show-overflow-tooltip />
            <el-table-column prop="relatedAmlReportNo" label="关联AML" width="110" show-overflow-tooltip />
            <el-table-column prop="summary" label="特征说明" min-width="115" show-overflow-tooltip />
            <el-table-column label="操作" width="145" fixed="right">
              <template #default="{ row }">
                <template v-if="(row.status === 'OPEN' || row.status === 'INVESTIGATING') && userStore.hasPerm('monitor:alert:manage')">
                  <el-button link type="danger" @click="onHandleFundAnomaly(row as FundAnomalyRow, 'CONFIRMED_SUSPICIOUS', true)">转AML可疑</el-button>
                  <el-button link type="info" @click="onHandleFundAnomaly(row as FundAnomalyRow, 'DISMISSED', false)">排除</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="fundAnomalyQuery.pageNo"
            v-model:page-size="fundAnomalyQuery.pageSize"
            :total="fundAnomalyTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadFundAnomalies"
          />
        </el-tab-pane>

        <el-tab-pane :label="`告警通知台 (${summary.openAlertCount ?? 0} 待处理)`" name="alerts">
          <div style="display: flex; gap: 8px; margin-bottom: 12px">
            <el-select v-model="alertQuery.status" placeholder="处置状态" clearable style="width: 130px" @change="loadAlerts">
              <el-option label="待处理 OPEN" value="OPEN" />
              <el-option label="已认领 ACKED" value="ACKED" />
              <el-option label="已闭环 RESOLVED" value="RESOLVED" />
            </el-select>
            <el-select v-model="alertQuery.severity" placeholder="级别" clearable style="width: 120px" @change="loadAlerts">
              <el-option label="严重 CRITICAL" value="CRITICAL" />
              <el-option label="警告 WARN" value="WARN" />
            </el-select>
            <el-button @click="loadAlerts">查询</el-button>
          </div>
          <el-table :data="alerts" stripe>
            <el-table-column prop="alertNo" label="告警编号" width="132" show-overflow-tooltip />
            <el-table-column prop="severity" label="级别" width="68" align="center">
              <template #default="{ row }">
                <el-tag :type="row.severity === 'CRITICAL' ? 'danger' : 'warning'" size="small">
                  {{ SEVERITY_LABELS[row.severity] || row.severity }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="category" label="分类" width="98" show-overflow-tooltip>
              <template #default="{ row }">{{ RULE_CATEGORY_LABELS[row.category] || row.category }}</template>
            </el-table-column>
            <el-table-column prop="title" label="告警标题" width="170" show-overflow-tooltip />
            <el-table-column prop="content" label="详情" min-width="150" show-overflow-tooltip />
            <el-table-column prop="notifyStatus" label="Webhook" width="92" show-overflow-tooltip />
            <el-table-column prop="status" label="状态" width="76">
              <template #default="{ row }">{{ ALERT_STATUS_LABELS[row.status] || row.status }}</template>
            </el-table-column>
            <el-table-column prop="createTime" label="触发时间" width="144" />
            <el-table-column label="操作" width="110" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'OPEN' && userStore.hasPerm('monitor:alert:manage')"
                  type="warning"
                  link
                  @click="onAck(row)"
                >
                  认领
                </el-button>
                <el-button
                  v-if="row.status !== 'RESOLVED' && userStore.hasPerm('monitor:alert:manage')"
                  type="primary"
                  link
                  @click="onResolve(row)"
                >
                  闭环
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="alertQuery.pageNo"
            v-model:page-size="alertQuery.pageSize"
            :total="alertTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadAlerts"
          />
        </el-tab-pane>

        <el-tab-pane label="告警规则与 Webhook 配置" name="rules">
          <el-table :data="rules" stripe>
            <el-table-column prop="ruleCode" label="规则编码" width="195" show-overflow-tooltip />
            <el-table-column prop="ruleName" label="规则名称" width="165" show-overflow-tooltip />
            <el-table-column prop="category" label="监控类别" width="104">
              <template #default="{ row }">{{ RULE_CATEGORY_LABELS[row.category] || row.category }}</template>
            </el-table-column>
            <el-table-column prop="severity" label="级别" width="68" align="center">
              <template #default="{ row }">
                <el-tag :type="row.severity === 'CRITICAL' ? 'danger' : 'warning'" size="small">
                  {{ SEVERITY_LABELS[row.severity] || row.severity }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="thresholdVal" label="阈值" width="66" align="center" />
            <el-table-column prop="cooldownMinutes" label="冷却(分)" width="74" align="center" />
            <el-table-column prop="webhookUrl" label="Webhook URL" min-width="130" show-overflow-tooltip />
            <el-table-column label="启用" width="66" align="center">
              <template #default="{ row }">
                <el-tag :type="row.enabled === 1 ? 'success' : 'info'" size="small">{{ row.enabled === 1 ? '启用' : '停用' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="120" fixed="right">
              <template #default="{ row }">
                <el-button v-if="userStore.hasPerm('monitor:alert:manage')" type="primary" link @click="openRuleEdit(row)">
                  编辑
                </el-button>
                <el-button
                  v-if="row.webhookUrl && userStore.hasPerm('monitor:alert:manage')"
                  type="success"
                  link
                  @click="onTestWebhook(row)"
                >
                  测试推送
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane :label="`SSE 实时事件流 (${liveEvents.length})`" name="stream">
          <el-table :data="liveEvents" stripe max-height="460">
            <el-table-column prop="id" label="游标ID" width="76" />
            <el-table-column prop="topic" label="主题" width="88" />
            <el-table-column prop="severity" label="级别" width="76" align="center">
              <template #default="{ row }">
                <el-tag :type="row.severity === 'CRITICAL' ? 'danger' : row.severity === 'WARN' ? 'warning' : 'info'" size="small">
                  {{ SEVERITY_LABELS[row.severity] || row.severity }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="bizNo" label="关联单号" width="150" show-overflow-tooltip />
            <el-table-column prop="title" label="事件标题" width="200" show-overflow-tooltip />
            <el-table-column prop="detail" label="事件摘要" min-width="180" show-overflow-tooltip />
            <el-table-column prop="createTime" label="发生时间" width="155" />
            <el-table-column label="跳转" width="68" fixed="right" align="center">
              <template #default="{ row }">
                <el-button v-if="row.targetPath" link type="primary" @click="router.push(row.targetPath)">查看</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="ruleDialogVisible" title="编辑告警规则与 Webhook" width="520px">
      <el-form label-width="110px">
        <el-form-item label="规则编码"><el-input v-model="ruleForm.ruleCode" disabled /></el-form-item>
        <el-form-item label="规则名称"><el-input v-model="ruleForm.ruleName" /></el-form-item>
        <el-form-item label="告警级别">
          <el-select v-model="ruleForm.severity" style="width: 100%">
            <el-option label="WARN" value="WARN" />
            <el-option label="CRITICAL" value="CRITICAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="触发阈值"><el-input-number v-model="ruleForm.thresholdVal" :min="1" /></el-form-item>
        <el-form-item label="冷却分钟"><el-input-number v-model="ruleForm.cooldownMinutes" :min="1" /></el-form-item>
        <el-form-item label="Webhook URL"><el-input v-model="ruleForm.webhookUrl" placeholder="https://...（可选，签名密钥走环境变量）" /></el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="ruleForm.enabled" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="onSaveRule">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.monitor-page { display: flex; flex-direction: column; gap: 14px; }
.head-bar { display: flex; justify-content: space-between; align-items: center; padding: 14px 18px; }
.head-title { font-size: 16px; font-weight: 700; color: var(--text-1); }
.head-sub { font-size: 12px; color: var(--text-2); margin-top: 4px; }
.head-actions { display: flex; gap: 8px; }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(136px, 1fr)); gap: 10px; }
.kpi { padding: 12px 14px; border-left: 3px solid var(--blue-600); }
.kpi.danger { border-left-color: #dc2626; }
.kpi.warn { border-left-color: #d97706; }
.kpi-label { font-size: 12px; color: var(--text-2); }
.kpi-val { font-size: 20px; font-weight: 700; margin-top: 4px; color: var(--text-1); }
.section-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 16px; }
.sec-title { font-size: 13px; font-weight: 600; color: var(--text-1); margin-bottom: 8px; }
</style>
