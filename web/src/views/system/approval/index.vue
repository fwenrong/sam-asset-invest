<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { fenToYuan } from '@/utils/money'
import {
  approveRequest,
  cancelApprovalRequest,
  getApprovalPage,
  getMyDataScope,
  listApprovalPolicies,
  rejectRequest,
  updateApprovalPolicy,
  type ApprovalPolicyRow,
  type ApprovalRequestRow,
  type DataScopeInfo,
} from '@/api/approval'

const userStore = useUserStore()

const ACTION_LABEL: Record<string, string> = {
  PAYOUT_RELEASE: '大额/高风险出款放行',
  MANUAL_ARRIVAL_RESOLVE: '未达账/错账人工处理',
  NAV_CORRECTION: '正式净值更正与重算',
  TA_REVERSAL_ADJUST: 'TA 错账冲正/调账',
  BANK_ACCOUNT_CHANGE: '客户/产品银行账户变更',
  DIVIDEND_LARGE_PAY: '大额分红派息发放',
  PRODUCT_LIQUIDATE: '产品清盘结算与返还',
}

const STATUS_LABEL: Record<string, string> = {
  PENDING: '待复核',
  APPROVED: '已通过生效',
  REJECTED: '已驳回',
  CANCELLED: '已撤回',
  FAILED: '执行失败',
}

const SCOPE_LABEL: Record<string, string> = {
  ALL: '全部机构',
  ORG: '本机构数据',
  SELF: '仅本人经办',
}

const activeTab = ref('requests')
const loading = ref(false)
const rows = ref<ApprovalRequestRow[]>([])
const total = ref(0)
const policies = ref<ApprovalPolicyRow[]>([])
const myScope = ref<DataScopeInfo | null>(null)

const query = reactive({
  pageNo: 1,
  pageSize: 10,
  actionType: '',
  status: 'PENDING',
  keyword: '',
})

const drawerVisible = ref(false)
const currentRow = ref<ApprovalRequestRow | null>(null)

const policyDialogVisible = ref(false)
const policySaving = ref(false)
const policyForm = reactive({
  id: '',
  actionType: '',
  actionName: '',
  dualControl: 1,
  strictDirectBlock: 0,
  amountThresholdYuan: 0,
  remark: '',
})

async function loadScope() {
  myScope.value = await getMyDataScope()
}

async function loadRequests() {
  loading.value = true
  try {
    const data = await getApprovalPage({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      actionType: query.actionType || undefined,
      status: query.status || undefined,
      keyword: query.keyword.trim() || undefined,
    })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

async function loadPolicies() {
  policies.value = await listApprovalPolicies()
}

function onSearch() {
  query.pageNo = 1
  loadRequests()
}

function openDetail(row: ApprovalRequestRow) {
  currentRow.value = row
  drawerVisible.value = true
}

function formatJson(raw?: string): string {
  if (!raw) return '—'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

function isSelfMaker(row: ApprovalRequestRow): boolean {
  return myScope.value?.username === row.makerUsername
}

async function onApprove(row: ApprovalRequestRow) {
  const { value: comment } = await ElMessageBox.prompt(
    `确认复核通过「${row.bizTitle}」？通过后将立即执行业务动作并写入审计快照。`,
    '双人复核确认（Checker）',
    { confirmButtonText: '确认通过并生效', cancelButtonText: '取消', inputPlaceholder: '可填写复核意见（选填）' }
  )
  await approveRequest({ id: row.id, comment: comment || '复核通过' })
  ElMessage.success(`工单 ${row.requestNo} 已复核通过并执行生效`)
  drawerVisible.value = false
  await loadRequests()
}

async function onReject(row: ApprovalRequestRow) {
  const { value: comment } = await ElMessageBox.prompt(
    `确认驳回「${row.bizTitle}」？请填写驳回原因：`,
    '复核驳回',
    {
      confirmButtonText: '确认驳回',
      cancelButtonText: '取消',
      inputValidator: (v) => (!!v && v.trim().length > 0) || '请填写驳回意见',
    }
  )
  await rejectRequest({ id: row.id, comment })
  ElMessage.warning(`工单 ${row.requestNo} 已驳回`)
  drawerVisible.value = false
  await loadRequests()
}

async function onCancel(row: ApprovalRequestRow) {
  await ElMessageBox.confirm(`确认撤回本人提交的待复核工单 ${row.requestNo}？`, '撤回工单', { type: 'warning' })
  await cancelApprovalRequest({ id: row.id, comment: '经办人主动撤回' })
  ElMessage.info(`工单 ${row.requestNo} 已撤回`)
  await loadRequests()
}

function openPolicyEdit(row: ApprovalPolicyRow) {
  Object.assign(policyForm, {
    id: row.id,
    actionType: row.actionType,
    actionName: row.actionName,
    dualControl: row.dualControl,
    strictDirectBlock: row.strictDirectBlock,
    amountThresholdYuan: Number(row.amountThreshold || 0) / 100,
    remark: row.remark || '',
  })
  policyDialogVisible.value = true
}

async function savePolicy() {
  policySaving.value = true
  try {
    await updateApprovalPolicy({
      id: policyForm.id,
      dualControl: policyForm.dualControl,
      strictDirectBlock: policyForm.strictDirectBlock,
      amountThreshold: Math.round((policyForm.amountThresholdYuan || 0) * 100),
      remark: policyForm.remark || undefined,
    })
    ElMessage.success('复核策略已更新')
    policyDialogVisible.value = false
    await loadPolicies()
  } finally {
    policySaving.value = false
  }
}

onMounted(async () => {
  await Promise.all([loadScope(), loadRequests(), loadPolicies()])
})
</script>

<template>
  <div>
    <div v-if="myScope" class="card scope-banner">
      <div>
        <strong>当前权限边界：</strong>
        机构 <el-tag size="small" type="info">{{ myScope.orgCode }}</el-tag>
        · 数据范围 <el-tag size="small" type="success">{{ SCOPE_LABEL[myScope.dataScope] || myScope.dataScope }}</el-tag>
        <span v-if="myScope.allowedProductTypes?.length" class="scope-hint">
          · 限定产品线类型: {{ myScope.allowedProductTypes.join(', ') }}
        </span>
      </div>
      <div class="scope-hint">双人复核硬约束：经办人（Maker）与复核人（Checker）必须为不同账号，禁止自审。</div>
    </div>

    <div class="card" style="padding: 16px; margin-top: 14px">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="复核工单队列" name="requests">
          <div class="toolbar-inline">
            <el-select v-model="query.status" placeholder="状态" clearable style="width: 140px" @change="onSearch">
              <el-option label="待复核" value="PENDING" />
              <el-option label="已通过生效" value="APPROVED" />
              <el-option label="已驳回" value="REJECTED" />
              <el-option label="已撤回" value="CANCELLED" />
            </el-select>
            <el-select v-model="query.actionType" placeholder="动作类型" clearable style="width: 190px" @change="onSearch">
              <el-option v-for="(label, code) in ACTION_LABEL" :key="code" :label="label" :value="code" />
            </el-select>
            <el-input
              v-model="query.keyword"
              placeholder="工单号 / 业务摘要 / 经办人"
              clearable
              style="width: 240px"
              @keyup.enter="onSearch"
            />
            <el-button type="primary" @click="onSearch">查询</el-button>
          </div>

          <el-table v-loading="loading" :data="rows" stripe style="margin-top: 12px" @row-click="openDetail">
            <el-table-column prop="requestNo" label="工单号" width="150" />
            <el-table-column label="高风险动作" width="170">
              <template #default="{ row }">
                {{ ACTION_LABEL[(row as ApprovalRequestRow).actionType] || (row as ApprovalRequestRow).actionType }}
              </template>
            </el-table-column>
            <el-table-column prop="bizTitle" label="业务摘要" min-width="200" show-overflow-tooltip />
            <el-table-column prop="orgCode" label="机构" width="90" />
            <el-table-column label="涉及金额" width="120" align="right">
              <template #default="{ row }">
                <span class="num">{{ Number((row as ApprovalRequestRow).amountFen || 0) > 0 ? fenToYuan(Number((row as ApprovalRequestRow).amountFen)) : '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="makerUsername" label="经办人(Maker)" width="115" />
            <el-table-column prop="checkerUsername" label="复核人(Checker)" width="120">
              <template #default="{ row }">
                {{ (row as ApprovalRequestRow).checkerUsername || '—' }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="105">
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="{ PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', CANCELLED: 'info', FAILED: 'danger' }[(row as ApprovalRequestRow).status] as any"
                >
                  {{ STATUS_LABEL[(row as ApprovalRequestRow).status] || (row as ApprovalRequestRow).status }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="createTime" label="提交时间" width="165" />
            <el-table-column label="操作" width="210" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click.stop="openDetail(row as ApprovalRequestRow)">快照详情</el-button>
                <template v-if="(row as ApprovalRequestRow).status === 'PENDING'">
                  <el-button
                    v-if="userStore.hasPerm('system:approval:check') && !isSelfMaker(row as ApprovalRequestRow)"
                    link
                    type="success"
                    @click.stop="onApprove(row as ApprovalRequestRow)"
                  >
                    复核通过
                  </el-button>
                  <el-button
                    v-if="userStore.hasPerm('system:approval:check') && !isSelfMaker(row as ApprovalRequestRow)"
                    link
                    type="danger"
                    @click.stop="onReject(row as ApprovalRequestRow)"
                  >
                    驳回
                  </el-button>
                  <el-button
                    v-if="isSelfMaker(row as ApprovalRequestRow)"
                    link
                    type="warning"
                    @click.stop="onCancel(row as ApprovalRequestRow)"
                  >
                    撤回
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
            @change="loadRequests"
          />
        </el-tab-pane>

        <el-tab-pane label="双人复核策略配置" name="policies">
          <el-table :data="policies" stripe>
            <el-table-column prop="actionType" label="策略编码" width="235" show-overflow-tooltip />
            <el-table-column prop="actionName" label="控制动作" width="180" />
            <el-table-column label="双人复核" width="100">
              <template #default="{ row }">
                <el-tag :type="row.dualControl === 1 ? 'success' : 'info'" size="small">
                  {{ row.dualControl === 1 ? '启用' : '关闭' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="禁直连模式" width="130">
              <template #default="{ row }">
                <el-tag :type="row.strictDirectBlock === 1 ? 'danger' : 'warning'" size="small">
                  {{ row.strictDirectBlock === 1 ? '严禁直连' : '按金额门槛' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="金额触发门槛" width="140" align="right">
              <template #default="{ row }">
                {{ Number(row.amountThreshold || 0) > 0 ? fenToYuan(Number(row.amountThreshold)) : '全额触发(0)' }}
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="策略说明" min-width="220" show-overflow-tooltip />
            <el-table-column label="操作" width="100">
              <template #default="{ row }">
                <el-button
                  v-if="userStore.hasPerm('system:approval:policy')"
                  link
                  type="primary"
                  @click="openPolicyEdit(row as ApprovalPolicyRow)"
                >
                  调整
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-drawer v-model="drawerVisible" title="复核工单变更快照详情" size="560px">
      <template v-if="currentRow">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="工单号">{{ currentRow.requestNo }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ STATUS_LABEL[currentRow.status] || currentRow.status }}</el-descriptions-item>
          <el-descriptions-item label="动作类型" :span="2">{{ ACTION_LABEL[currentRow.actionType] || currentRow.actionType }}</el-descriptions-item>
          <el-descriptions-item label="经办人(Maker)">{{ currentRow.makerUsername }}</el-descriptions-item>
          <el-descriptions-item label="复核人(Checker)">{{ currentRow.checkerUsername || '待复核' }}</el-descriptions-item>
          <el-descriptions-item label="提交原因" :span="2">{{ currentRow.reason }}</el-descriptions-item>
          <el-descriptions-item label="复核意见" :span="2">{{ currentRow.checkerComment || '—' }}</el-descriptions-item>
          <el-descriptions-item label="执行摘要" :span="2">{{ currentRow.execResult || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="snap-title">变更前快照（Before）</div>
        <pre class="snap-box">{{ formatJson(currentRow.beforeValue) }}</pre>

        <div class="snap-title">执行后快照（After）</div>
        <pre class="snap-box">{{ formatJson(currentRow.afterValue) }}</pre>

        <div class="snap-title">请求载荷（Payload）</div>
        <pre class="snap-box">{{ formatJson(currentRow.payloadJson) }}</pre>
      </template>
    </el-drawer>

    <el-dialog v-model="policyDialogVisible" :title="`调整策略 · ${policyForm.actionName}`" width="460px">
      <el-form :model="policyForm" label-width="110px">
        <el-form-item label="双人复核总开关">
          <el-switch v-model="policyForm.dualControl" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="关闭" />
        </el-form-item>
        <el-form-item label="严禁直连绕过">
          <el-switch v-model="policyForm.strictDirectBlock" :active-value="1" :inactive-value="0" active-text="强制复核" inactive-text="按门槛" />
        </el-form-item>
        <el-form-item label="金额阈值(元)">
          <el-input-number v-model="policyForm.amountThresholdYuan" :min="0" :precision="2" style="width: 220px" />
        </el-form-item>
        <el-form-item label="策略说明">
          <el-input v-model="policyForm.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="policyDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="policySaving" @click="savePolicy">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.scope-banner {
  padding: 12px 16px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.scope-hint {
  font-size: 12px;
  color: var(--text-3);
}
.toolbar-inline {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.snap-title {
  margin: 14px 0 6px;
  font-weight: 600;
  font-size: 13px;
}
.snap-box {
  margin: 0;
  padding: 10px;
  border-radius: 6px;
  background: var(--surface-2);
  border: 1px solid var(--border);
  font-size: 12px;
  line-height: 1.45;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
