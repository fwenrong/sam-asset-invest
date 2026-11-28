<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  confirmArrival,
  confirmPayoutArrival,
  ensureBills,
  executeTransfer,
  getBillPage,
  getSummary,
  type SettlementBill,
} from '@/api/settlement'
import { fenToYuan } from '@/utils/money'

const userStore = useUserStore()

const TAB = { PURCHASE: 0, REDEEM: 1 }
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
  load()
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
  await ElMessageBox.confirm(
    `确认向 ${row.bankName || '客户账户'}（尾号 ${row.bankAccountNo?.slice(-4) || '****'}）划款 ¥${fmtMoney(row.amount)}？`,
    '执行划款',
    { type: 'warning' },
  )
  await executeTransfer(row.id)
  ElMessage.success('划款已执行，等待到账确认')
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
      </div>
      <div class="filter-row">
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
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="billNo" label="单据号" width="165" />
        <el-table-column prop="orderNo" label="关联订单号" width="165" />
        <el-table-column prop="customerName" label="客户" min-width="140" show-overflow-tooltip />
        <el-table-column label="金额（元）" width="130" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as SettlementBill).amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="收付账户" min-width="160" show-overflow-tooltip>
          <template #default="{ row }">
            {{ (row as SettlementBill).bankName || '—' }}
            <span v-if="(row as SettlementBill).bankAccountNo" class="bank-no">
              （尾号 {{ (row as SettlementBill).bankAccountNo!.slice(-4) }}）
            </span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <span class="status-pill" :class="BILL_STATUS_CLASS[(row as SettlementBill).status]">
              <span class="dot" />{{ BILL_STATUS_LABELS[(row as SettlementBill).status] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="划款通道" width="90">
          <template #default="{ row }">
            {{ (row as SettlementBill).channelName || '—' }}
          </template>
        </el-table-column>
        <el-table-column label="通道流水号" width="150">
          <template #default="{ row }">
            <span class="channel-txn">{{ (row as SettlementBill).channelTxnNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="confirmTime" label="确认时间" width="170" />
        <el-table-column label="操作" width="150" fixed="right">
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
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}

.kpi {
  padding: 16px 20px;
}

.kpi-label {
  font-size: 12px;
  color: var(--text-2);
}

.kpi-value {
  font-size: 22px;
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
  border-radius: 8px;
  padding: 5px 18px;
  font-size: 12.5px;
  cursor: pointer;
}

.type-tab.active {
  background: var(--blue-600);
  border-color: var(--blue-600);
  color: #fff;
}

.type-tab.redeem.active {
  background: #8b5cf6;
  border-color: #8b5cf6;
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
