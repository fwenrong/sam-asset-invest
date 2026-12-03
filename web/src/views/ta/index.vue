<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  batchConfirm,
  dailyCheck,
  getConfirmPage,
  getLedgerPage,
  getTodaySummary,
  type LedgerEntry,
  type TaConfirm,
} from '@/api/ta'
import { fenToYuan } from '@/utils/money'

const userStore = useUserStore()

const activePane = ref<'confirm' | 'ledger'>('confirm')
const LEDGER_BIZ = ['申购', '赎回', '红利再投', '初始登记', '基金转出', '基金转入']
const CONFIRM_BIZ = ['申购确认', '赎回确认', '红利再投确认', '—', '基金转出确认', '基金转入确认']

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

onMounted(load)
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
      <div class="toolbar-spacer" />
      <el-radio-group v-model="activePane">
        <el-radio-button value="confirm">确认记录</el-radio-button>
        <el-radio-button value="ledger">份额台账</el-radio-button>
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
