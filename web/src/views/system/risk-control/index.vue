<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { fenToYuan, yuanToFen } from '@/utils/money'
import {
  addBlacklist,
  createRiskRuleVersion,
  getActiveRiskRule,
  getBlacklistPage,
  getRiskEvidencePage,
  listRiskRuleVersions,
  publishRiskRuleVersion,
  releaseBlacklist,
  verifyRiskEvidence,
  type RiskBlacklistRow,
  type RiskRuleVersionRow,
  type TradeRiskEvidenceRow,
} from '@/api/risk'

const userStore = useUserStore()
const activeTab = ref<'rules' | 'blacklist' | 'evidence'>('rules')

const BLACKLIST_MODE_LABELS: Record<string, string> = {
  PURCHASE_ONLY: '仅限申购/转入',
  ALL: '全业务强拦截',
}
const DECISION_LABELS: Record<string, string> = {
  PASS: '通过',
  WARN: '提示/冷静期',
  BLOCK: '拦截',
}

const activeRule = ref<RiskRuleVersionRow | null>(null)
const versions = ref<RiskRuleVersionRow[]>([])
const ruleDialogVisible = ref(false)
const ruleForm = reactive({
  ruleCode: 'GLOBAL_TRADE_RISK',
  ruleName: '全平台交易准入与适当性风控规则',
  singleOrderLimitYuan: '' as string,
  dailyCustLimitYuan: '' as string,
  defaultCoolingHours: 24,
  forbidCrossRisk: 0,
  blacklistBlockMode: 'PURCHASE_ONLY',
  largeRedeemAlertYuan: '500000',
  remark: '',
  publishImmediately: true,
})

const blacklist = ref<RiskBlacklistRow[]>([])
const blTotal = ref(0)
const blQuery = reactive({ targetType: '', status: 1 as number | undefined, keyword: '', pageNo: 1, pageSize: 10 })
const blDialogVisible = ref(false)
const blForm = reactive({
  targetType: 'CUSTOMER_ID',
  targetValue: '',
  targetName: '',
  riskLevel: 'HIGH',
  source: 'MANUAL',
  reason: '',
})

const evidences = ref<TradeRiskEvidenceRow[]>([])
const evTotal = ref(0)
const evQuery = reactive({ decision: '', keyword: '', pageNo: 1, pageSize: 10 })
const evDetailVisible = ref(false)
const evCurrent = ref<TradeRiskEvidenceRow | null>(null)

async function loadRules() {
  const [act, list] = await Promise.all([getActiveRiskRule(), listRiskRuleVersions()])
  activeRule.value = act
  versions.value = list
}

async function loadBlacklist() {
  const res = await getBlacklistPage({
    targetType: blQuery.targetType || undefined,
    status: blQuery.status,
    keyword: blQuery.keyword || undefined,
    pageNo: blQuery.pageNo,
    pageSize: blQuery.pageSize,
  })
  blacklist.value = res.list
  blTotal.value = Number(res.total)
}

async function loadEvidences() {
  const res = await getRiskEvidencePage({
    decision: evQuery.decision || undefined,
    keyword: evQuery.keyword || undefined,
    pageNo: evQuery.pageNo,
    pageSize: evQuery.pageSize,
  })
  evidences.value = res.list
  evTotal.value = Number(res.total)
}

async function onCreateRule() {
  await createRiskRuleVersion(
    {
      ruleCode: ruleForm.ruleCode,
      ruleName: ruleForm.ruleName,
      singleOrderLimitFen: ruleForm.singleOrderLimitYuan.trim() ? String(yuanToFen(Number(ruleForm.singleOrderLimitYuan))) : null,
      dailyCustLimitFen: ruleForm.dailyCustLimitYuan.trim() ? String(yuanToFen(Number(ruleForm.dailyCustLimitYuan))) : null,
      defaultCoolingHours: ruleForm.defaultCoolingHours,
      forbidCrossRisk: ruleForm.forbidCrossRisk,
      blacklistBlockMode: ruleForm.blacklistBlockMode,
      largeRedeemAlertFen: String(yuanToFen(Number(ruleForm.largeRedeemAlertYuan || 500000))),
      remark: ruleForm.remark,
    },
    ruleForm.publishImmediately,
  )
  ElMessage.success(ruleForm.publishImmediately ? '新风控规则版本已创建并发布生效' : '新风控规则草稿已创建')
  ruleDialogVisible.value = false
  await loadRules()
}

async function onPublishRule(row: any) {
  await ElMessageBox.confirm(`确定发布激活 ${row.ruleCode} v${row.versionNo}？旧生效版本将自动归档退役。`, '发布风控规则')
  await publishRiskRuleVersion(row.id)
  ElMessage.success(`规则 v${row.versionNo} 已生效`)
  await loadRules()
}

async function onAddBlacklist() {
  await addBlacklist({ ...blForm })
  ElMessage.success('已加入交易风控黑名单')
  blDialogVisible.value = false
  blForm.targetValue = ''
  blForm.targetName = ''
  blForm.reason = ''
  await loadBlacklist()
}

async function onReleaseBlacklist(row: any) {
  const { value } = await ElMessageBox.prompt('请输入解除黑名单审批/核实说明', `解除 ${row.blacklistNo}`, {
    inputPlaceholder: '例如：经 AML 复核排除风险',
  })
  await releaseBlacklist(row.id, value)
  ElMessage.success(`黑名单 ${row.blacklistNo} 已解除`)
  await loadBlacklist()
}

async function onVerifyEvidence(row: any) {
  const res = await verifyRiskEvidence(row.id)
  if (res.intact) {
    ElMessage.success(`证据 ${res.evidenceNo} SHA-256 校验通过（未被篡改）`)
  } else {
    ElMessage.error(`证据 ${res.evidenceNo} SHA-256 校验不一致！`)
  }
}

function openEvidence(row: any) {
  evCurrent.value = row
  evDetailVisible.value = true
}

onMounted(async () => {
  await Promise.all([loadRules(), loadBlacklist(), loadEvidences()])
})
</script>

<template>
  <div class="risk-page">
    <div v-if="activeRule" class="card banner">
      <div>
        <div class="banner-title">当前生效风控规则：{{ activeRule.ruleName }}（{{ activeRule.ruleCode }} · v{{ activeRule.versionNo }}）</div>
        <div class="banner-sub mono">
          全局单笔上限：{{ activeRule.singleOrderLimitFen ? `¥${fenToYuan(activeRule.singleOrderLimitFen)}` : '按产品配置' }} ·
          全局单日上限：{{ activeRule.dailyCustLimitFen ? `¥${fenToYuan(activeRule.dailyCustLimitFen)}` : '按产品配置' }} ·
          默认冷静期：{{ activeRule.defaultCoolingHours }}h ·
          全局禁止跨风险：{{ activeRule.forbidCrossRisk === 1 ? '开启' : '按产品规则' }} ·
          黑名单模式：{{ BLACKLIST_MODE_LABELS[activeRule.blacklistBlockMode] || activeRule.blacklistBlockMode }}
        </div>
      </div>
      <el-button v-if="userStore.hasPerm('trade:risk:manage')" type="primary" @click="ruleDialogVisible = true">
        新建规则版本
      </el-button>
    </div>

    <div class="card" style="padding: 14px 16px">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="风控规则版本管理" name="rules">
          <el-table :data="versions" stripe>
            <el-table-column prop="versionNo" label="版本" width="64" align="center">
              <template #default="{ row }">v{{ row.versionNo }}</template>
            </el-table-column>
            <el-table-column prop="ruleName" label="规则名称" width="165" show-overflow-tooltip />
            <el-table-column prop="status" label="状态" width="78" align="center">
              <template #default="{ row }">
                <el-tag :type="row.status === 'ACTIVE' ? 'success' : row.status === 'DRAFT' ? 'warning' : 'info'" size="small">
                  {{ ({ ACTIVE: '生效中', DRAFT: '草稿', ARCHIVED: '已归档' } as Record<string, string>)[row.status] || row.status }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="单笔上限" width="106" align="right">
              <template #default="{ row }">{{ row.singleOrderLimitFen ? `¥${fenToYuan(row.singleOrderLimitFen)}` : '不限' }}</template>
            </el-table-column>
            <el-table-column label="单日上限" width="106" align="right">
              <template #default="{ row }">{{ row.dailyCustLimitFen ? `¥${fenToYuan(row.dailyCustLimitFen)}` : '不限' }}</template>
            </el-table-column>
            <el-table-column prop="defaultCoolingHours" label="冷静期(h)" width="78" align="center" />
            <el-table-column prop="blacklistBlockMode" label="黑名单模式" width="115">
              <template #default="{ row }">
                {{ BLACKLIST_MODE_LABELS[row.blacklistBlockMode] || row.blacklistBlockMode }}
              </template>
            </el-table-column>
            <el-table-column prop="publishedBy" label="发布人" width="84" />
            <el-table-column prop="remark" label="变更说明" min-width="150" show-overflow-tooltip />
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'DRAFT' && userStore.hasPerm('trade:risk:manage')"
                  type="primary"
                  link
                  @click="onPublishRule(row)"
                >
                  发布生效
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="交易风控与 AML 黑名单" name="blacklist">
          <div style="display: flex; gap: 8px; margin-bottom: 12px">
            <el-select v-model="blQuery.targetType" placeholder="拦截维度" clearable style="width: 150px" @change="loadBlacklist">
              <el-option label="客户ID / 编号" value="CUSTOMER_ID" />
              <el-option label="证件号" value="CERT_NO" />
              <el-option label="银行账号" value="BANK_ACCOUNT" />
              <el-option label="手机号" value="MOBILE" />
            </el-select>
            <el-select v-model="blQuery.status" placeholder="状态" clearable style="width: 120px" @change="loadBlacklist">
              <el-option label="生效拦截" :value="1" />
              <el-option label="已解除" :value="0" />
            </el-select>
            <el-input v-model="blQuery.keyword" placeholder="关键词检索" clearable style="width: 200px" @keyup.enter="loadBlacklist" />
            <el-button type="primary" @click="loadBlacklist">查询</el-button>
            <el-button v-if="userStore.hasPerm('trade:risk:manage')" type="danger" plain @click="blDialogVisible = true">
              新增黑名单
            </el-button>
          </div>
          <el-table :data="blacklist" stripe>
            <el-table-column prop="blacklistNo" label="黑名单编号" width="150" />
            <el-table-column prop="targetType" label="维度" width="130" />
            <el-table-column prop="targetValue" label="目标值" width="175" />
            <el-table-column prop="targetName" label="主体名称" width="140" />
            <el-table-column prop="source" label="来源" width="90" />
            <el-table-column prop="riskLevel" label="等级" width="90" />
            <el-table-column prop="reason" label="列入原因" min-width="200" show-overflow-tooltip />
            <el-table-column label="状态" width="85" align="center">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'danger' : 'info'" size="small">{{ row.status === 1 ? '生效' : '已解除' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 1 && userStore.hasPerm('trade:risk:manage')"
                  type="primary"
                  link
                  @click="onReleaseBlacklist(row)"
                >
                  解除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="blQuery.pageNo"
            v-model:page-size="blQuery.pageSize"
            :total="blTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadBlacklist"
          />
        </el-tab-pane>

        <el-tab-pane label="不可篡改风控证据留存台账" name="evidence">
          <div style="display: flex; gap: 8px; margin-bottom: 12px">
            <el-select v-model="evQuery.decision" placeholder="风控裁决" clearable style="width: 130px" @change="loadEvidences">
              <el-option label="通过 PASS" value="PASS" />
              <el-option label="提示/冷静期 WARN" value="WARN" />
              <el-option label="拦截 BLOCK" value="BLOCK" />
            </el-select>
            <el-input v-model="evQuery.keyword" placeholder="证据编号 / 订单号 / 客户 / 产品" clearable style="width: 240px" @keyup.enter="loadEvidences" />
            <el-button type="primary" @click="loadEvidences">查询</el-button>
          </div>
          <el-table :data="evidences" stripe>
            <el-table-column prop="evidenceNo" label="证据编号" width="160" />
            <el-table-column prop="decision" label="裁决" width="105" align="center">
              <template #default="{ row }">
                <el-tag :type="row.decision === 'BLOCK' ? 'danger' : row.decision === 'WARN' ? 'warning' : 'success'" size="small">
                  {{ DECISION_LABELS[row.decision] || row.decision }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="ruleVersionNo" label="规则版本" width="85" align="center">
              <template #default="{ row }">{{ row.ruleVersionNo ? `v${row.ruleVersionNo}` : '-' }}</template>
            </el-table-column>
            <el-table-column prop="orderNo" label="订单号" width="160" />
            <el-table-column prop="customerName" label="客户" width="120" />
            <el-table-column prop="productCode" label="产品代码" width="90" />
            <el-table-column prop="hitReason" label="命中/裁决说明" min-width="220" show-overflow-tooltip />
            <el-table-column prop="evidenceSha256" label="SHA-256 摘要" width="150" show-overflow-tooltip />
            <el-table-column prop="createTime" label="留存时间" width="160" />
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-button type="primary" link @click="openEvidence(row)">详情</el-button>
                <el-button type="success" link @click="onVerifyEvidence(row)">验签</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-model:current-page="evQuery.pageNo"
            v-model:page-size="evQuery.pageSize"
            :total="evTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadEvidences"
          />
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="ruleDialogVisible" title="新建可运营风控规则版本" width="540px">
      <el-form label-width="140px">
        <el-form-item label="规则名称"><el-input v-model="ruleForm.ruleName" /></el-form-item>
        <el-form-item label="全局单笔上限(元)"><el-input v-model="ruleForm.singleOrderLimitYuan" placeholder="留空表示按产品上限" /></el-form-item>
        <el-form-item label="全局单日上限(元)"><el-input v-model="ruleForm.dailyCustLimitYuan" placeholder="留空表示按产品上限" /></el-form-item>
        <el-form-item label="越级默认冷静期(h)"><el-input-number v-model="ruleForm.defaultCoolingHours" :min="0" :max="168" /></el-form-item>
        <el-form-item label="全平台禁止跨风险">
          <el-switch v-model="ruleForm.forbidCrossRisk" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="黑名单拦截模式">
          <el-select v-model="ruleForm.blacklistBlockMode" style="width: 100%">
            <el-option label="仅限申购/转入（拦截申购/定投/转入，保障赎回）" value="PURCHASE_ONLY" />
            <el-option label="全业务强拦截（拦截申购、赎回、转换及定投）" value="ALL" />
          </el-select>
        </el-form-item>
        <el-form-item label="版本说明"><el-input v-model="ruleForm.remark" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="立即发布生效"><el-switch v-model="ruleForm.publishImmediately" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="onCreateRule">提交</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="blDialogVisible" title="新增交易风控黑名单" width="500px">
      <el-form label-width="100px">
        <el-form-item label="拦截维度">
          <el-select v-model="blForm.targetType" style="width: 100%">
            <el-option label="客户 ID / 客户号" value="CUSTOMER_ID" />
            <el-option label="证件号" value="CERT_NO" />
            <el-option label="银行账号" value="BANK_ACCOUNT" />
            <el-option label="手机号" value="MOBILE" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标值"><el-input v-model="blForm.targetValue" placeholder="精准匹配的 ID/证件号/卡号/手机号" /></el-form-item>
        <el-form-item label="主体名称"><el-input v-model="blForm.targetName" /></el-form-item>
        <el-form-item label="风险等级">
          <el-select v-model="blForm.riskLevel" style="width: 100%">
            <el-option label="高风险" value="HIGH" />
            <el-option label="极高风险" value="CRITICAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="名单来源">
          <el-select v-model="blForm.source" style="width: 100%">
            <el-option label="人工加入" value="MANUAL" />
            <el-option label="反洗钱推送" value="AML" />
            <el-option label="制裁名单" value="SANCTION" />
            <el-option label="欺诈拦截" value="FRAUD" />
          </el-select>
        </el-form-item>
        <el-form-item label="列入原因"><el-input v-model="blForm.reason" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="blDialogVisible = false">取消</el-button>
        <el-button type="danger" @click="onAddBlacklist">确认加入黑名单</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="evDetailVisible" title="风控证据不可篡改快照详情" width="640px">
      <pre v-if="evCurrent" class="ev-pre">{{ evCurrent.evidenceJson }}</pre>
    </el-dialog>
  </div>
</template>

<style scoped>
.risk-page { display: flex; flex-direction: column; gap: 14px; }
.banner { display: flex; justify-content: space-between; align-items: center; padding: 14px 18px; border-left: 4px solid var(--blue-600); }
.banner-title { font-size: 15px; font-weight: 700; color: var(--text-1); }
.banner-sub { font-size: 12px; color: var(--text-2); margin-top: 4px; }
.ev-pre { background: #f8fafc; border: 1px solid var(--border); padding: 12px; border-radius: 6px; white-space: pre-wrap; word-break: break-all; font-size: 12px; max-height: 420px; overflow: auto; }
</style>
