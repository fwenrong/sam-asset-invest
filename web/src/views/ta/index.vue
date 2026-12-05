<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  batchConfirm,
  checkHugeRedeem,
  dailyCheck,
  getConfirmPage,
  getHugeRedeemPage,
  getLedgerPage,
  getMoneyFundAccruals,
  getTodaySummary,
  processHugeRedeem,
  settleMoneyFundYield,
  type HugeRedeemCheckResp,
  type HugeRedeemDecisionRow,
  type LedgerEntry,
  type MoneyFundAccrualRow,
  type TaConfirm,
} from '@/api/ta'
import { getProductPage, type ProductRow } from '@/api/product'
import { fenToYuan } from '@/utils/money'

const userStore = useUserStore()

const activePane = ref<'confirm' | 'ledger' | 'huge' | 'accrual'>('confirm')
const LEDGER_BIZ = ['申购', '赎回', '红利再投', '初始登记', '基金转出', '基金转入', '货币收益结转', 'T+0快赎']
const CONFIRM_BIZ = ['申购确认', '赎回确认', '红利再投确认', '—', '基金转出确认', '基金转入确认', '货币收益结转', 'T+0快赎确认']

const loading = ref(false)
const confirms = ref<TaConfirm[]>([])
const entries = ref<LedgerEntry[]>([])
const confirmTotal = ref(0)
const ledgerTotal = ref(0)
const summary = ref({ count: 0, shares: '0', amount: '0', fee: '0' })

const confirmQuery = reactive({ pageNo: 1, pageSize: 10 })
const ledgerQuery = reactive({ pageNo: 1, pageSize: 10, bizType: undefined as number | undefined })

async function load() {
  loading.value = true
  try {
    const [c, s] = await Promise.all([
      getConfirmPage({ pageNo: confirmQuery.pageNo, pageSize: confirmQuery.pageSize }),
      getTodaySummary(),
    ])
    confirms.value = c.list
    confirmTotal.value = Number(c.total)
    summary.value = s
    const l = await getLedgerPage({
      pageNo: ledgerQuery.pageNo,
      pageSize: ledgerQuery.pageSize,
      bizType: ledgerQuery.bizType,
    })
    entries.value = l.list
    ledgerTotal.value = Number(l.total)
  } finally {
    loading.value = false
  }
}

function fmt(v?: string | number, digits = 2): string {
  if (v === undefined || v === null) return '—'
  return Number(v).toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

/** 金额展示：后端存分，统一转元（千分位 + 2 位小数）；份额/净值用 fmt */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

/** 批量确认（T+1） */
const batchRunning = ref(false)
async function onBatchConfirm() {
  await ElMessageBox.confirm(
    '将扫描全部「已缴款」申购订单与「待确认」赎回订单，按最新净值完成份额确认与登记。确认执行？',
    'T+1 批量确认',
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

/** 日终核对 */
async function onDailyCheck() {
  const diffs = await dailyCheck()
  if (diffs.length === 0) {
    ElMessage.success('日终核对通过：份额台账重算与持仓表完全一致')
  } else {
    ElMessage.error(`日终核对发现 ${diffs.length} 处差异，请检查台账分录`)
    console.warn('dailyCheck diffs:', diffs)
  }
}

/* ---------- 巨额赎回检测与处置 ---------- */
const products = ref<ProductRow[]>([])
const hugeDecisions = ref<HugeRedeemDecisionRow[]>([])
const hugeTotal = ref(0)
const hugeQuery = reactive({ pageNo: 1, pageSize: 10, productId: '' })
const hugeDialogVisible = ref(false)
const hugeForm = reactive({ productId: '', tradeDate: new Date().toISOString().slice(0, 10), policy: 'PRORATA' })
const hugeCheckResult = ref<HugeRedeemCheckResp | null>(null)
const hugeWorking = ref(false)

async function ensureProductsLoaded() {
  if (products.value.length === 0) {
    const res = await getProductPage({ pageNo: 1, pageSize: 200 })
    products.value = res.list
  }
}

async function loadHugeDecisions() {
  const res = await getHugeRedeemPage({
    productId: hugeQuery.productId || undefined,
    pageNo: hugeQuery.pageNo,
    pageSize: hugeQuery.pageSize,
  })
  hugeDecisions.value = res.list
  hugeTotal.value = Number(res.total)
}

async function openHugeDialog() {
  await ensureProductsLoaded()
  hugeCheckResult.value = null
  if (!hugeForm.productId && products.value.length > 0) {
    hugeForm.productId = products.value[0].id
  }
  hugeDialogVisible.value = true
}

async function onCheckHuge() {
  if (!hugeForm.productId) {
    ElMessage.warning('请选择基金产品')
    return
  }
  hugeWorking.value = true
  try {
    hugeCheckResult.value = await checkHugeRedeem(hugeForm.productId, hugeForm.tradeDate || undefined)
    if (hugeCheckResult.value.policy) hugeForm.policy = hugeCheckResult.value.policy
  } finally {
    hugeWorking.value = false
  }
}

async function onProcessHuge() {
  if (!hugeForm.productId) return
  hugeWorking.value = true
  try {
    await processHugeRedeem(hugeForm.productId, hugeForm.tradeDate || undefined, hugeForm.policy)
    ElMessage.success('巨额赎回处置已执行')
    hugeDialogVisible.value = false
    activePane.value = 'huge'
    await loadHugeDecisions()
    await load()
  } finally {
    hugeWorking.value = false
  }
}

/* ---------- 货币基金收益结转 ---------- */
const moneyFunds = computed(() => products.value.filter((p) => p.type === 3))
const accruals = ref<MoneyFundAccrualRow[]>([])
const accrualTotal = ref(0)
const accrualQuery = reactive({ pageNo: 1, pageSize: 10, productId: '' })
const yieldDialogVisible = ref(false)
const yieldForm = reactive({
  productId: '',
  yieldDate: new Date().toISOString().slice(0, 10),
  profit10k: 0.65,
  annualized7d: 2.38,
})
const yieldWorking = ref(false)

async function loadAccruals() {
  const res = await getMoneyFundAccruals({
    productId: accrualQuery.productId || undefined,
    pageNo: accrualQuery.pageNo,
    pageSize: accrualQuery.pageSize,
  })
  accruals.value = res.list
  accrualTotal.value = Number(res.total)
}

async function openYieldDialog() {
  await ensureProductsLoaded()
  if (!yieldForm.productId && moneyFunds.value.length > 0) {
    yieldForm.productId = moneyFunds.value[0].id
  }
  yieldDialogVisible.value = true
}

async function onSettleYield() {
  if (!yieldForm.productId || !yieldForm.profit10k) {
    ElMessage.warning('请选择货币基金并填写万份收益')
    return
  }
  yieldWorking.value = true
  try {
    const r = await settleMoneyFundYield(
      yieldForm.productId,
      yieldForm.profit10k,
      yieldForm.yieldDate || undefined,
      yieldForm.annualized7d || undefined,
    )
    ElMessage.success(`结转完成：成功 ${r.settledCount} 户，跳过 ${r.skippedCount} 户，合计增发 ${r.totalGainShares} 份`)
    yieldDialogVisible.value = false
    activePane.value = 'accrual'
    await loadAccruals()
    await load()
  } finally {
    yieldWorking.value = false
  }
}

onMounted(async () => {
  await load()
  loadHugeDecisions().catch(() => {})
  loadAccruals().catch(() => {})
})
</script>

<template>
  <div>
    <div class="kpi-grid">
      <div class="kpi card">
        <div class="kpi-label">今日确认笔数</div>
        <div class="kpi-value num info">{{ summary.count }}</div>
      </div>
      <div class="kpi card">
        <div class="kpi-label">今日确认份额</div>
        <div class="kpi-value num">{{ fmt(summary.shares) }}</div>
      </div>
      <div class="kpi card">
        <div class="kpi-label">今日确认金额（元）</div>
        <div class="kpi-value num gold">¥{{ fmtMoney(summary.amount) }}</div>
      </div>
      <div class="kpi card">
        <div class="kpi-label">今日费用（元）</div>
        <div class="kpi-value num">¥{{ fmtMoney(summary.fee) }}</div>
      </div>
    </div>

    <div class="toolbar card">
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="primary" :loading="batchRunning" @click="onBatchConfirm">
        T+1 批量确认登记
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="warning" plain @click="onDailyCheck">
        日终核对
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="danger" plain @click="openHugeDialog">
        巨额赎回处置
      </el-button>
      <el-button v-if="userStore.hasPerm('ta:confirm')" type="success" plain @click="openYieldDialog">
        货币收益结转
      </el-button>
      <div class="toolbar-spacer" />
      <el-radio-group v-model="activePane">
        <el-radio-button value="confirm">确认记录</el-radio-button>
        <el-radio-button value="ledger">份额台账</el-radio-button>
        <el-radio-button value="huge" @click="loadHugeDecisions">巨额赎回记录</el-radio-button>
        <el-radio-button value="accrual" @click="loadAccruals">货币结转流水</el-radio-button>
      </el-radio-group>
    </div>

    <!-- 确认记录 -->
    <div v-show="activePane === 'confirm'" class="table card">
      <el-table v-loading="loading" :data="confirms" stripe>
        <el-table-column prop="confirmNo" label="确认编号" width="160" />
        <el-table-column label="业务类型" width="110">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as TaConfirm).bizType === 0 ? 'purchase' : (row as TaConfirm).bizType === 1 ? 'redeem' : 'reinvest'">
              {{ CONFIRM_BIZ[(row as TaConfirm).bizType] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="orderNo" label="订单号" width="165" />
        <el-table-column prop="customerName" label="客户" min-width="120" show-overflow-tooltip />
        <el-table-column prop="productName" label="产品" min-width="160" show-overflow-tooltip />
        <el-table-column label="确认净值" width="95" align="right">
          <template #default="{ row }">
            <span class="num">{{ Number((row as TaConfirm).nav).toFixed(4) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="确认份额" width="110" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as TaConfirm).confirmShares) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="确认金额" width="120" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as TaConfirm).confirmAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="费用" width="90" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as TaConfirm).fee) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="confirmDate" label="确认日" width="110" />
      </el-table>
      <el-pagination
        v-model:current-page="confirmQuery.pageNo"
        v-model:page-size="confirmQuery.pageSize"
        :total="confirmTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 份额台账（期初→变动→期末） -->
    <div v-show="activePane === 'ledger'" class="table card">
      <el-select
        v-model="ledgerQuery.bizType"
        placeholder="业务类型"
        clearable
        style="width: 140px; margin-bottom: 12px"
        @change="load"
      >
        <el-option v-for="(label, i) in LEDGER_BIZ" :key="i" :label="label" :value="i" />
      </el-select>
      <el-table v-loading="loading" :data="entries" stripe>
        <el-table-column prop="bizDate" label="业务日期" width="110" />
        <el-table-column label="业务类型" width="100">
          <template #default="{ row }">
            <span class="biz-tag" :class="(row as LedgerEntry).bizType === 0 ? 'purchase' : (row as LedgerEntry).bizType === 1 ? 'redeem' : 'reinvest'">
              {{ LEDGER_BIZ[(row as LedgerEntry).bizType] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="confirmNo" label="确认编号" width="160" />
        <el-table-column label="变动份额" width="120" align="right">
          <template #default="{ row }">
            <span class="num" :class="Number((row as LedgerEntry).changeShares) >= 0 ? 'up' : 'down'">
              {{ Number((row as LedgerEntry).changeShares) >= 0 ? '+' : '' }}{{ fmt((row as LedgerEntry).changeShares) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="变动后份额" width="120" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as LedgerEntry).afterShares) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="适用净值" width="95" align="right">
          <template #default="{ row }">
            <span class="num">{{ (row as LedgerEntry).nav ? Number((row as LedgerEntry).nav).toFixed(4) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="发生金额" width="120" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as LedgerEntry).amount) }}</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="ledgerQuery.pageNo"
        v-model:page-size="ledgerQuery.pageSize"
        :total="ledgerTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <!-- 巨额赎回处置记录 -->
    <div v-show="activePane === 'huge'" class="table card">
      <el-table :data="hugeDecisions" stripe>
        <el-table-column prop="tradeDate" label="交易日" width="105" />
        <el-table-column prop="productName" label="产品" min-width="150" show-overflow-tooltip />
        <el-table-column label="上日总份额" width="115" align="right">
          <template #default="{ row }"><span class="num">{{ fmt(row.prevTotalShares) }}</span></template>
        </el-table-column>
        <el-table-column label="净赎回 / 比例" width="135" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt(row.netRedeemShares) }} ({{ (Number(row.ratio) * 100).toFixed(2) }}%)</span>
          </template>
        </el-table-column>
        <el-table-column prop="policy" label="处置策略" width="95" />
        <el-table-column label="确认 / 顺延 / 取消份额" min-width="190" align="right">
          <template #default="{ row }">
            <span class="num">
              {{ fmt(row.confirmedShares) }} / {{ fmt(row.deferredShares) }} / {{ fmt(row.cancelledShares) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="95" />
      </el-table>
      <el-pagination
        v-model:current-page="hugeQuery.pageNo"
        v-model:page-size="hugeQuery.pageSize"
        :total="hugeTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadHugeDecisions"
      />
    </div>

    <!-- 货币基金每日结转流水 -->
    <div v-show="activePane === 'accrual'" class="table card">
      <el-table :data="accruals" stripe>
        <el-table-column prop="accrualDate" label="结转日期" width="110" />
        <el-table-column prop="productId" label="产品ID" width="110" />
        <el-table-column prop="customerId" label="客户ID" width="110" />
        <el-table-column label="计息份额" width="120" align="right">
          <template #default="{ row }"><span class="num">{{ fmt(row.holdingShares) }}</span></template>
        </el-table-column>
        <el-table-column label="万份收益(元)" width="110" align="right">
          <template #default="{ row }"><span class="num">{{ Number(row.profit10k).toFixed(4) }}</span></template>
        </el-table-column>
        <el-table-column label="结转增发份额" width="130" align="right">
          <template #default="{ row }"><span class="num up">+{{ fmt(row.sharesGain, 4) }}</span></template>
        </el-table-column>
        <el-table-column prop="ledgerNo" label="关联台账流水" min-width="160" />
      </el-table>
      <el-pagination
        v-model:current-page="accrualQuery.pageNo"
        v-model:page-size="accrualQuery.pageSize"
        :total="accrualTotal"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="loadAccruals"
      />
    </div>

    <!-- 巨额赎回检测与处置弹窗 -->
    <el-dialog v-model="hugeDialogVisible" title="巨额赎回检测与比例/顺延处置" width="520px">
      <el-form label-width="96px">
        <el-form-item label="基金产品">
          <el-select v-model="hugeForm.productId" filterable style="width: 100%">
            <el-option v-for="p in products" :key="p.id" :label="`${p.shortName || p.name} (${p.productCode})`" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="申请交易日">
          <el-date-picker v-model="hugeForm.tradeDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
          <el-button type="primary" plain style="margin-left: 8px" :loading="hugeWorking" @click="onCheckHuge">检测触发</el-button>
        </el-form-item>
        <el-form-item label="处置策略">
          <el-radio-group v-model="hugeForm.policy">
            <el-radio value="PRORATA">按比例确认(剩余顺延/撤销)</el-radio>
            <el-radio value="DEFER">超额顺延下一交易日</el-radio>
            <el-radio value="CANCEL">取消超额赎回</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-descriptions v-if="hugeCheckResult" :column="2" border size="small">
          <el-descriptions-item label="是否触发">
            <el-tag :type="hugeCheckResult.triggered ? 'danger' : 'success'">
              {{ hugeCheckResult.triggered ? '已触发巨额赎回' : '未超过阈值' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="净赎回比例">
            {{ (Number(hugeCheckResult.ratio) * 100).toFixed(2) }}% (阈值 {{ (Number(hugeCheckResult.threshold) * 100).toFixed(2) }}%)
          </el-descriptions-item>
          <el-descriptions-item label="上日总份额">{{ fmt(hugeCheckResult.prevTotalShares) }}</el-descriptions-item>
          <el-descriptions-item label="当日可确认限额">{{ fmt(hugeCheckResult.quotaShares) }}</el-descriptions-item>
          <el-descriptions-item label="申请赎回">{{ fmt(hugeCheckResult.redeemAppliedShares) }}</el-descriptions-item>
          <el-descriptions-item label="申请申购">{{ fmt(hugeCheckResult.purchaseAppliedShares) }}</el-descriptions-item>
        </el-descriptions>
      </el-form>
      <template #footer>
        <el-button @click="hugeDialogVisible = false">关闭</el-button>
        <el-button type="danger" :disabled="!hugeCheckResult?.triggered" :loading="hugeWorking" @click="onProcessHuge">执行处置</el-button>
      </template>
    </el-dialog>

    <!-- 货币基金收益结转弹窗 -->
    <el-dialog v-model="yieldDialogVisible" title="货币型基金每日收益结转" width="460px">
      <el-form label-width="110px">
        <el-form-item label="货币基金">
          <el-select v-model="yieldForm.productId" filterable style="width: 100%">
            <el-option v-for="p in moneyFunds" :key="p.id" :label="`${p.shortName || p.name} (${p.productCode})`" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="结转日期">
          <el-date-picker v-model="yieldForm.yieldDate" type="date" value-format="YYYY-MM-DD" style="width: 220px" />
        </el-form-item>
        <el-form-item label="每万份收益(元)">
          <el-input-number v-model="yieldForm.profit10k" :precision="4" :step="0.01" :min="0.0001" style="width: 220px" />
        </el-form-item>
        <el-form-item label="7日年化(%)">
          <el-input-number v-model="yieldForm.annualized7d" :precision="4" :step="0.05" :min="0" style="width: 220px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="yieldDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="yieldWorking" @click="onSettleYield">执行日结转</el-button>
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

.kpi-value.info {
  color: var(--blue-600);
}

.toolbar-spacer {
  flex: 1;
}
</style>
