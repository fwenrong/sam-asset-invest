<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  createCustomer,
  getCustomerDetail,
  getCustomerPage,
  getFundTxnPage,
  listCustomerGatewayChannels,
  rechargeFundAccount,
  updateCustomer,
  updateCustomerStatus,
  updateFundAccountStatus,
  verifyBankCardFourFactor,
  withdrawFundAccount,
  type CustomerRow,
  type CustomerSave,
  type FundAccount,
  type FundTxnRow,
} from '@/api/customer'
import { getHoldingsByCustomer, type HoldingRow } from '@/api/holding'
import { getOrderPage, type OrderRow } from '@/api/trade'
import { fetchDictOptions, type DictDataRow } from '@/api/system'
import BankSelect from '@/components/BankSelect.vue'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()
const route = useRoute()

const loading = ref(false)
const rows = ref<CustomerRow[]>([])
const total = ref(0)

const query = reactive({
  pageNo: 1,
  pageSize: 10,
  keyword: '',
  type: undefined as number | undefined,
  riskLevel: '' as string,
  status: undefined as number | undefined,
})

const TYPE_LABELS = ['个人', '机构']
const CERT_LABELS = ['身份证', '统一社会信用代码', '护照']

/* ---------- 数据字典（系统管理·数据字典 维护，内置常量兜底） ---------- */
const dictTypeOptions = ref<DictDataRow[]>([])
const dictCertOptions = ref<DictDataRow[]>([])
const dictRiskOptions = ref<DictDataRow[]>([])

async function loadDicts() {
  const [typeRes, certRes, riskRes] = await Promise.allSettled([
    fetchDictOptions('customer_type'),
    fetchDictOptions('cert_type'),
    fetchDictOptions('risk_level'),
  ])
  if (typeRes.status === 'fulfilled') dictTypeOptions.value = typeRes.value
  if (certRes.status === 'fulfilled') dictCertOptions.value = certRes.value
  if (riskRes.status === 'fulfilled') dictRiskOptions.value = riskRes.value
}

/** 数字值字典选项（value 转 number，供类型/证件绑定） */
const typeSelectOptions = computed(() =>
  dictTypeOptions.value.map((r) => ({ label: r.label, value: Number(r.value) })),
)
const certSelectOptions = computed(() =>
  dictCertOptions.value.map((r) => ({ label: r.label, value: Number(r.value) })),
)

/** 字典翻译显示名；字典未加载或无匹配时回退内置常量 */
function dictLabel(rows: DictDataRow[], value: string | number | null | undefined, fallback: string[]) {
  if (value === null || value === undefined) return '—'
  const hit = rows.find((r) => r.value === String(value))
  return hit?.label ?? fallback[Number(value)] ?? String(value)
}

async function load() {
  loading.value = true
  try {
    const data = await getCustomerPage({
      ...query,
      riskLevel: query.riskLevel || undefined,
    })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

/* ---------- 详情抽屉 ---------- */
const drawerVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<CustomerRow | null>(null)
const holdings = ref<HoldingRow[]>([])
const recentOrders = ref<OrderRow[]>([])
const fundTxns = ref<FundTxnRow[]>([])

const FUND_BIZ_LABELS: Record<string, string> = {
  PURCHASE_FREEZE: '申购冻结',
  PURCHASE_UNFREEZE: '撤单解冻',
  PURCHASE_DEDUCT: '缴款实扣',
  REDEEM_INFLOW: '赎回入账',
  DIVIDEND_INFLOW: '分红入账',
  RECHARGE: '充值入账',
  WITHDRAW: '提现出金',
  WITHDRAW_FREEZE: '提现冻结',
  WITHDRAW_UNFREEZE: '退票解冻',
}

const gatewayChannels = ref<Array<{ channelCode: string; channelName: string; asyncMode: number; enabled: number; supportBiz: string }>>([])
async function ensureGatewayChannels() {
  if (gatewayChannels.value.length) return
  try {
    gatewayChannels.value = (await listCustomerGatewayChannels()).filter((c) => c.enabled === 1)
  } catch {
    gatewayChannels.value = []
  }
}

/* ---------- 资金账户网关充提 & 四要素实名认证 ---------- */
const fundAdjustVisible = ref(false)
const fundAdjustSaving = ref(false)
const fundAdjustMode = ref<'recharge' | 'withdraw'>('recharge')
const fundAdjustAccount = ref<FundAccount | null>(null)
const fundAdjustForm = reactive({
  amountYuan: 10000 as number | undefined,
  channelCode: 'mock',
  remark: '',
})

async function onFundAdjust(acc: FundAccount, mode: 'recharge' | 'withdraw') {
  await ensureGatewayChannels()
  fundAdjustMode.value = mode
  fundAdjustAccount.value = acc
  fundAdjustForm.amountYuan = mode === 'recharge' ? 10000 : 1000
  fundAdjustForm.channelCode = 'mock'
  fundAdjustForm.remark = ''
  fundAdjustVisible.value = true
}

async function submitFundAdjust() {
  if (!fundAdjustAccount.value || !fundAdjustForm.amountYuan || fundAdjustForm.amountYuan <= 0) {
    ElMessage.warning('请输入大于 0 的有效金额')
    return
  }
  fundAdjustSaving.value = true
  try {
    const payload = {
      accountId: fundAdjustAccount.value.id,
      amount: yuanToFen(fundAdjustForm.amountYuan),
      channelCode: fundAdjustForm.channelCode || undefined,
      remark: fundAdjustForm.remark || undefined,
    }
    const res =
      fundAdjustMode.value === 'recharge'
        ? await rechargeFundAccount(payload)
        : await withdrawFundAccount(payload)
    if (res.status === 'PROCESSING') {
      ElMessage.warning(`已提交资金网关异步受理中（流水 ${res.gatewayTxnNo || ''}），待回调/对账单核销`)
    } else {
      ElMessage.success(fundAdjustMode.value === 'recharge' ? '充值已即时入账' : '提现已即时出金')
    }
    fundAdjustVisible.value = false
    if (detail.value) {
      await openDetail(detail.value)
    }
  } finally {
    fundAdjustSaving.value = false
  }
}

const verifyDialogVisible = ref(false)
const verifySaving = ref(false)
const verifyAccount = ref<FundAccount | null>(null)
const verifyForm = reactive({
  channelCode: 'mock',
  accountName: '',
  idNo: '',
  bankAccountNo: '',
  mobile: '',
})

async function openVerifyDialog(acc: FundAccount) {
  await ensureGatewayChannels()
  verifyAccount.value = acc
  verifyForm.channelCode = 'mock'
  verifyForm.accountName = acc.bankAccountName || detail.value?.name || ''
  verifyForm.idNo = detail.value?.certNo || ''
  verifyForm.bankAccountNo = acc.bankAccountNo || ''
  verifyForm.mobile = acc.verifyMobile || detail.value?.mobile || ''
  verifyDialogVisible.value = true
}

async function submitVerify() {
  if (!verifyAccount.value) return
  verifySaving.value = true
  try {
    const res = await verifyBankCardFourFactor({
      accountId: verifyAccount.value.id,
      channelCode: verifyForm.channelCode || undefined,
      accountName: verifyForm.accountName || undefined,
      idNo: verifyForm.idNo || undefined,
      bankAccountNo: verifyForm.bankAccountNo || undefined,
      mobile: verifyForm.mobile || undefined,
    })
    if (res.passed) {
      ElMessage.success(`四要素实名认证通过（流水 ${res.verifyNo}）`)
      verifyDialogVisible.value = false
    } else {
      ElMessage.error(`四要素认证未通过：${res.failReason || '银行校验拒绝'}`)
    }
    if (detail.value) {
      await openDetail(detail.value)
    }
  } finally {
    verifySaving.value = false
  }
}

async function openDetail(row: CustomerRow) {
  drawerVisible.value = true
  detailLoading.value = true
  try {
    detail.value = await getCustomerDetail(row.id)
    const [h, o, tx] = await Promise.all([
      getHoldingsByCustomer(row.id),
      getOrderPage({ pageNo: 1, pageSize: 5, customerId: row.id }),
      getFundTxnPage({ pageNo: 1, pageSize: 10, customerId: row.id }),
    ])
    holdings.value = h
    recentOrders.value = o.list
    fundTxns.value = tx.list
  } finally {
    detailLoading.value = false
  }
}

/* ---------- 新增 / 编辑 ---------- */
const dialogVisible = ref(false)
const dialogTitle = ref('新增客户')
const saving = ref(false)
const formRef = ref()
const form = reactive<CustomerSave>({
  name: '',
  type: 0,
  certType: 0,
  certNo: '',
  mobile: '',
  email: '',
  riskLevel: 'R2',
  riskExpireDate: '',
  professionalInvestor: 0,
  remark: '',
  bankAccount: { bankName: '', bankNo: '', bankAccountNo: '', bankAccountName: '' },
})

const rules = {
  name: [{ required: true, message: '请输入客户名称', trigger: 'blur' }],
  certNo: [{ required: true, message: '请输入证件号码', trigger: 'blur' }],
}

function openCreate() {
  dialogTitle.value = '新增客户'
  Object.assign(form, {
    id: undefined,
    name: '',
    type: 0,
    certType: 0,
    certNo: '',
    mobile: '',
    email: '',
    riskLevel: 'R2',
    riskExpireDate: '',
    professionalInvestor: 0,
    remark: '',
    bankAccount: { bankName: '', bankNo: '', bankAccountNo: '', bankAccountName: '' },
  })
  dialogVisible.value = true
}

function openEdit(row: CustomerRow) {
  dialogTitle.value = '编辑客户'
  Object.assign(form, {
    id: row.id,
    name: row.name,
    type: row.type,
    certType: row.certType,
    certNo: row.certNo,
    mobile: row.mobile,
    email: row.email,
    riskLevel: row.riskLevel,
    riskExpireDate: row.riskExpireDate || '',
    professionalInvestor: row.professionalInvestor ?? 0,
    remark: row.remark,
    bankAccount: { bankName: '', bankNo: '', bankAccountNo: '', bankAccountName: '' },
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
    if (form.id) {
      await updateCustomer(form)
      ElMessage.success('客户已更新')
    } else {
      await createCustomer(form)
      ElMessage.success('客户已创建')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

/* ---------- 冻结 / 解冻 ---------- */
async function toggleStatus(row: CustomerRow) {
  const next = row.status === 0 ? 1 : 0
  await ElMessageBox.confirm(
    `确认${next === 1 ? '冻结' : '解冻'}客户「${row.name}」？${
      next === 1
        ? '冻结后将同步冻结其资金账户，且不可发起新交易。'
        : '解冻后将同步恢复其名下资金账户状态。'
    }`,
    '提示',
    { type: 'warning' },
  )
  await updateCustomerStatus(row.id, next)
  ElMessage.success(next === 1 ? '已冻结' : '已解冻')
  await load()
}

async function toggleAccountStatus(acc: FundAccount) {
  const next = acc.status === 0 ? 1 : 0
  await ElMessageBox.confirm(
    `确认${next === 1 ? '冻结' : '解冻'}资金账户「${acc.accountNo}」？`,
    '提示',
    { type: 'warning' },
  )
  await updateFundAccountStatus(acc.id, next)
  ElMessage.success(next === 1 ? '资金账户已冻结' : '资金账户已解冻')
  if (detail.value) {
    await openDetail(detail.value)
  }
  await load()
}

onMounted(() => {
  // 顶栏全局搜索跳转带关键词
  if (route.query.keyword) {
    query.keyword = route.query.keyword as string
  }
  load()
  loadDicts()
})
</script>

<template>
  <div>
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="客户名称 / 编号 / 证件号"
        clearable
        style="width: 240px"
        @keyup.enter="load"
      />
      <el-select v-model="query.type" placeholder="客户类型" clearable style="width: 120px">
        <el-option v-for="o in typeSelectOptions" :key="o.value" :label="o.label" :value="o.value" />
      </el-select>
      <el-select v-model="query.riskLevel" placeholder="风险等级" clearable style="width: 120px">
        <el-option v-for="o in dictRiskOptions" :key="o.value" :label="o.label" :value="o.value" />
      </el-select>
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 110px">
        <el-option label="正常" :value="0" />
        <el-option label="冻结" :value="1" />
      </el-select>
      <el-button type="primary" @click="load">查询</el-button>
      <el-button v-if="userStore.hasPerm('customer:save')" type="primary" plain @click="openCreate">
        新增客户
      </el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe @row-click="openDetail">
        <el-table-column prop="customerNo" label="客户编号" width="110" />
        <el-table-column prop="name" label="客户名称" min-width="140" show-overflow-tooltip />
        <el-table-column label="类型" width="70">
          <template #default="{ row }">
            <el-tag :type="row.type === 1 ? 'warning' : 'info'" size="small" effect="plain">
              {{ dictLabel(dictTypeOptions, row.type, TYPE_LABELS) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="certNo" label="证件号码" width="165" show-overflow-tooltip />
        <el-table-column prop="mobile" label="手机号" width="115" />
        <el-table-column label="风险等级" width="115" align="center">
          <template #default="{ row }">
            <span class="risk">{{ row.riskLevel }}</span>
            <el-tag v-if="row.riskExpired" type="danger" size="small" style="margin-left: 4px">测评过期</el-tag>
            <el-tag v-else-if="row.professionalInvestor === 1" type="success" size="small" style="margin-left: 4px">专业</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="76">
          <template #default="{ row }">
            <span class="status-pill" :class="row.status === 0 ? 'ok' : 'frozen'">
              <span class="dot" />{{ row.status === 0 ? '正常' : '冻结' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="152" />
        <el-table-column label="操作" width="106" fixed="right" align="center">
          <template #default="{ row }">
            <el-button
              v-if="userStore.hasPerm('customer:save')"
              link
              type="primary"
              @click.stop="openEdit(row as CustomerRow)"
            >
              编辑
            </el-button>
            <el-button
              v-if="userStore.hasPerm('customer:save')"
              link
              :type="(row as CustomerRow).status === 0 ? 'danger' : 'success'"
              @click.stop="toggleStatus(row as CustomerRow)"
            >
              {{ (row as CustomerRow).status === 0 ? '冻结' : '解冻' }}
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
    <el-drawer v-model="drawerVisible" title="客户详情" size="720px">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <div class="detail-head">
            <el-avatar :size="44" class="detail-avatar">{{ detail.name.slice(0, 1) }}</el-avatar>
            <div>
              <div class="detail-name">
                {{ detail.name }}
                <span class="status-pill" :class="detail.status === 0 ? 'ok' : 'frozen'">
                  <span class="dot" />{{ detail.status === 0 ? '正常' : '冻结' }}
                </span>
              </div>
              <div class="detail-sub">{{ detail.customerNo }} · {{ dictLabel(dictTypeOptions, detail.type, TYPE_LABELS) }} · {{ detail.riskLevel }}</div>
            </div>
          </div>

          <el-descriptions :column="2" border size="small" style="margin-top: 14px">
            <el-descriptions-item label="证件类型">{{ dictLabel(dictCertOptions, detail.certType, CERT_LABELS) }}</el-descriptions-item>
            <el-descriptions-item label="证件号码">{{ detail.certNo }}</el-descriptions-item>
            <el-descriptions-item label="手机号">{{ detail.mobile || '—' }}</el-descriptions-item>
            <el-descriptions-item label="邮箱">{{ detail.email || '—' }}</el-descriptions-item>
            <el-descriptions-item label="测评有效期">
              <span :style="detail.riskExpired ? 'color:#dc2626;font-weight:600' : ''">
                {{ detail.riskExpireDate || '未设置' }}{{ detail.riskExpired ? '（已过期）' : '' }}
              </span>
            </el-descriptions-item>
            <el-descriptions-item label="投资者类别">
              {{ detail.professionalInvestor === 1 ? '专业投资者' : '普通投资者' }}
            </el-descriptions-item>
          </el-descriptions>

          <div class="section-title">资金账户（{{ detail.fundAccounts?.length || 0 }}）</div>
          <el-table :data="detail.fundAccounts || []" size="small" border>
            <el-table-column label="账户编号" width="136">
              <template #default="{ row }">
                <div>{{ (row as FundAccount).accountNo }}</div>
                <el-tag v-if="row.status === 1" size="small" type="danger" style="margin-top: 2px">已冻结</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="银行与认证" min-width="145">
              <template #default="{ row }">
                <div>{{ (row as FundAccount).bankName || '—' }}</div>
                <el-tag
                  size="small"
                  :type="(row as FundAccount).verifyStatus === 1 ? 'success' : (row as FundAccount).verifyStatus === 2 ? 'danger' : 'info'"
                  style="margin-top: 2px"
                >
                  {{
                    (row as FundAccount).verifyStatus === 1
                      ? `四要素已认证（${(row as FundAccount).verifyChannel || 'mock'}）`
                      : (row as FundAccount).verifyStatus === 2
                        ? '四要素失败'
                        : '未认证'
                  }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="可用/冻结/总余额(元)" min-width="155" align="right">
              <template #default="{ row }">
                <div class="num" style="font-weight: 600">{{ fenToYuan(row.availableBalance ?? row.balance) }}</div>
                <div class="num" style="font-size: 11px; color: var(--text-3)">
                  总 {{ fenToYuan(row.balance) }} / 冻 {{ fenToYuan(row.frozenBalance || 0) }}
                </div>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="185" fixed="right" align="center">
              <template #default="{ row }">
                <div style="display: flex; flex-wrap: wrap; justify-content: center; gap: 2px 6px">
                <el-button
                  v-if="userStore.hasPerm('customer:save') && row.status === 0"
                  link type="success" size="small"
                  @click="openVerifyDialog(row as FundAccount)"
                >四要素认证</el-button>
                <el-button
                  v-if="userStore.hasPerm('customer:save') && row.status === 0"
                  link type="primary" size="small"
                  @click="onFundAdjust(row as FundAccount, 'recharge')"
                >充值</el-button>
                <el-button
                  v-if="userStore.hasPerm('customer:save') && row.status === 0"
                  link type="warning" size="small"
                  @click="onFundAdjust(row as FundAccount, 'withdraw')"
                >提现</el-button>
                <el-button
                  v-if="userStore.hasPerm('customer:save') && (row.status === 0 || detail.status === 0)"
                  link :type="row.status === 0 ? 'danger' : 'success'" size="small"
                  @click="toggleAccountStatus(row as FundAccount)"
                >{{ row.status === 0 ? '冻结' : '解冻' }}</el-button>
                <span v-else-if="row.status === 1 && detail.status === 1" style="font-size: 12px; color: var(--text-3)">
                  随客户冻结
                </span>
                </div>
              </template>
            </el-table-column>
          </el-table>

          <div class="section-title">持仓（{{ holdings.length }}）</div>
          <el-table v-if="holdings.length" :data="holdings" size="small" border>
            <el-table-column prop="productCode" label="代码" width="68" />
            <el-table-column prop="productName" label="产品" min-width="120" show-overflow-tooltip />
            <el-table-column label="可用/在途冻结" width="120" align="right">
              <template #default="{ row }">
                <div class="num">{{ Number(row.availableShares ?? row.shares).toFixed(2) }}</div>
                <div v-if="Number(row.frozenShares || 0) > 0" class="num" style="font-size: 11px; color: #d97706">
                  冻 {{ Number(row.frozenShares).toFixed(2) }}
                </div>
              </template>
            </el-table-column>
            <el-table-column label="市值" width="100" align="right">
              <template #default="{ row }">
                <span class="num">{{ fenToYuan(row.marketValue) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="浮盈" width="85" align="right">
              <template #default="{ row }">
                <span class="num" :class="Number(row.profit) >= 0 ? 'up' : 'down'">
                  {{ Number(row.profit) >= 0 ? '+' : '' }}{{ fenToYuan(row.profit) }}
                </span>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="暂无持仓" :image-size="48" />

          <div class="section-title">资金流水（{{ fundTxns.length }}）</div>
          <el-table v-if="fundTxns.length" :data="fundTxns" size="small" border>
            <el-table-column label="类型" width="84">
              <template #default="{ row }">{{ FUND_BIZ_LABELS[row.bizType] || row.bizType }}</template>
            </el-table-column>
            <el-table-column label="发生额" width="98" align="right">
              <template #default="{ row }"><span class="num">{{ fenToYuan(row.amount) }}</span></template>
            </el-table-column>
            <el-table-column label="变动后可用" width="102" align="right">
              <template #default="{ row }">
                <span class="num">{{ fenToYuan(Number(row.afterBalance) - Number(row.afterFrozen)) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="摘要" min-width="110" show-overflow-tooltip />
          </el-table>
          <el-empty v-else description="暂无资金流水" :image-size="40" />

          <div class="section-title">近期交易（{{ recentOrders.length }}）</div>
          <el-table v-if="recentOrders.length" :data="recentOrders" size="small" border>
            <el-table-column prop="orderNo" label="订单号" width="140" />
            <el-table-column label="类型" width="64">
              <template #default="{ row }">
                <span class="biz-tag" :class="row.bizType === 0 ? 'purchase' : 'redeem'">
                  {{ row.bizType === 0 ? '申购' : '赎回' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="金额" width="100" align="right">
              <template #default="{ row }">
                <span class="num">{{ fenToYuan(row.amount) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="statusLabel" label="状态" width="80" />
            <el-table-column prop="applyDate" label="申请日" width="95" />
          </el-table>
          <el-empty v-else description="暂无交易记录" :image-size="48" />
        </template>
      </div>
    </el-drawer>

    <!-- 新增 / 编辑 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="客户名称" prop="name">
          <el-input v-model="form.name" placeholder="个人姓名或机构全称" />
        </el-form-item>
        <el-form-item label="客户类型">
          <el-radio-group v-model="form.type">
            <el-radio v-for="o in typeSelectOptions" :key="o.value" :value="o.value">{{ o.label }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="证件类型">
          <el-select v-model="form.certType" style="width: 200px">
            <el-option v-for="o in certSelectOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="证件号码" prop="certNo">
          <el-input v-model="form.certNo" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.mobile" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="form.email" />
        </el-form-item>
        <el-form-item label="风险等级">
          <el-select v-model="form.riskLevel" style="width: 120px">
            <el-option v-for="o in dictRiskOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="测评有效期">
          <el-date-picker
            v-model="form.riskExpireDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="默认创建起1年有效"
            clearable
            style="width: 180px"
          />
        </el-form-item>
        <el-form-item label="投资者类别">
          <el-radio-group v-model="form.professionalInvestor">
            <el-radio :value="0">普通投资者</el-radio>
            <el-radio :value="1">专业投资者</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-divider content-position="left">资金账户</el-divider>
        <el-form-item label="开户行">
          <BankSelect
            v-model:bank-no="form.bankAccount!.bankNo"
            v-model:bank-name="form.bankAccount!.bankName"
            head-placeholder="搜索总行，如：工商"
          />
        </el-form-item>
        <el-form-item label="银行账号">
          <el-input v-model="form.bankAccount!.bankAccountNo" placeholder="填写后保存将开立新资金账户（余额自 0 起）" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <!-- 资金账户网关充提弹窗 -->
    <el-dialog
      v-model="fundAdjustVisible"
      :title="`${fundAdjustMode === 'recharge' ? '资金账户充值' : '资金账户提现'} · ${fundAdjustAccount?.accountNo || ''}`"
      width="480px"
    >
      <el-form :model="fundAdjustForm" label-width="96px">
        <el-form-item label="资金通道">
          <el-select v-model="fundAdjustForm.channelCode" style="width: 100%">
            <el-option
              v-for="ch in gatewayChannels"
              :key="ch.channelCode"
              :label="`${ch.channelName} (${ch.asyncMode === 1 ? '异步PROCESSING' : '同步即时'})`"
              :value="ch.channelCode"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="金额（元）">
          <el-input-number v-model="fundAdjustForm.amountYuan" :min="0.01" :precision="2" style="width: 220px" />
        </el-form-item>
        <el-form-item label="摘要备注">
          <el-input v-model="fundAdjustForm.remark" maxlength="160" placeholder="可选交易说明" />
        </el-form-item>
        <div style="font-size: 12px; color: var(--text-3); padding-left: 16px">
          异步银行通道下，提现将实时冻结在途余额，待银行 Webhook 或对账单核销后扣划或退票解冻；非 mock 通道提现需先通过四要素认证。
        </div>
      </el-form>
      <template #footer>
        <el-button @click="fundAdjustVisible = false">取消</el-button>
        <el-button type="primary" :loading="fundAdjustSaving" @click="submitFundAdjust">提交</el-button>
      </template>
    </el-dialog>

    <!-- 银行卡四要素实名认证弹窗 -->
    <el-dialog
      v-model="verifyDialogVisible"
      :title="`银行卡四要素实名认证 · ${verifyAccount?.accountNo || ''}`"
      width="480px"
    >
      <el-form :model="verifyForm" label-width="96px">
        <el-form-item label="认证通道">
          <el-select v-model="verifyForm.channelCode" style="width: 100%">
            <el-option
              v-for="ch in gatewayChannels"
              :key="ch.channelCode"
              :label="ch.channelName"
              :value="ch.channelCode"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="持卡人姓名">
          <el-input v-model="verifyForm.accountName" />
        </el-form-item>
        <el-form-item label="证件号码">
          <el-input v-model="verifyForm.idNo" />
        </el-form-item>
        <el-form-item label="银行卡号">
          <el-input v-model="verifyForm.bankAccountNo" />
        </el-form-item>
        <el-form-item label="预留手机号">
          <el-input v-model="verifyForm.mobile" placeholder="11 位银行预留手机号" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="verifyDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="verifySaving" @click="submitVerify">发起认证</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.risk {
  color: var(--text-2);
  font-weight: 600;
}

.detail-head {
  display: flex;
  gap: 12px;
  align-items: center;
}

.detail-avatar {
  background: linear-gradient(135deg, var(--blue-600), var(--blue-700));
  color: #fff;
  font-size: 18px;
}

.detail-name {
  font-size: 16px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 8px;
}

.detail-sub {
  font-size: 12px;
  color: var(--text-3);
  margin-top: 2px;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  margin: 18px 0 8px;
}
</style>
