<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowUp } from '@element-plus/icons-vue'
import { getHoldingPage, type HoldingRow } from '@/api/holding'
import { submitMethodChange } from '@/api/dividend'
import { useUserStore } from '@/stores/user'
import { fenToYuan, yuanToFen } from '@/utils/money'

const userStore = useUserStore()
const loading = ref(false)
const rows = ref<HoldingRow[]>([])
const total = ref(0)
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  customerId: undefined as string | undefined,
  customerKeyword: '',
  productCode: '',
  productName: '',
  minShares: undefined as number | undefined,
  maxShares: undefined as number | undefined,
  minProfitYuan: undefined as number | undefined,
  maxProfitYuan: undefined as number | undefined,
  minProfitRate: undefined as number | undefined,
  maxProfitRate: undefined as number | undefined,
})

async function load() {
  loading.value = true
  try {
    const data = await getHoldingPage({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      customerId: query.customerId,
      customerKeyword: query.customerKeyword.trim() || undefined,
      productCode: query.productCode.trim() || undefined,
      productName: query.productName.trim() || undefined,
      minShares: query.minShares,
      maxShares: query.maxShares,
      minProfit: query.minProfitYuan !== undefined ? yuanToFen(query.minProfitYuan) : undefined,
      maxProfit: query.maxProfitYuan !== undefined ? yuanToFen(query.maxProfitYuan) : undefined,
      minProfitRate: query.minProfitRate,
      maxProfitRate: query.maxProfitRate,
    })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

function onSearch() {
  query.pageNo = 1
  load()
}

function onReset() {
  query.pageNo = 1
  query.customerId = undefined
  query.customerKeyword = ''
  query.productCode = ''
  query.productName = ''
  query.minShares = undefined
  query.maxShares = undefined
  query.minProfitYuan = undefined
  query.maxProfitYuan = undefined
  query.minProfitRate = undefined
  query.maxProfitRate = undefined
  load()
}

function fmt(v?: string | number, digits = 2): string {
  if (v === undefined || v === null) return '—'
  return Number(v).toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

/** 金额展示：后端存分，统一转元；份额/净值/比例用 fmt */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '—'
  return fenToYuan(v)
}

onMounted(load)

async function onToggleDividendMethod(row: HoldingRow) {
  const current = row.dividendMethod === 1 ? 1 : 0
  const toMethod = current === 1 ? 0 : 1
  const label = toMethod === 1 ? '红利再投' : '现金分红'
  await ElMessageBox.confirm(
    `确认为客户「${row.customerName}」持有的「${row.productName}」提交分红方式变更单，改为「${label}」？`,
    '提交分红方式变更单',
    { type: 'info' },
  )
  const change = await submitMethodChange({
    customerId: row.customerId,
    productId: row.productId,
    toMethod,
    remark: `持仓页发起变更为${label}`,
  })
  ElMessage.success(`变更单 ${change.changeNo} 已创建（待生效），请前往「分红管理」确认生效`)
}
</script>

<template>
  <div>
    <div class="tip-bar">盈亏遵循国内惯例：红涨绿跌，并以 +/− 符号与百分比双重表达</div>

    <div class="card filter-card">
      <div class="filter-row">
        <el-input
          v-model="query.customerKeyword"
          placeholder="客户姓名 / 客户号"
          clearable
          style="width: 170px"
          @keyup.enter="onSearch"
        />
        <el-input
          v-model="query.productCode"
          placeholder="产品代码（如 910001）"
          clearable
          style="width: 160px"
          @keyup.enter="onSearch"
        />
        <el-input
          v-model="query.productName"
          placeholder="产品名称"
          clearable
          style="width: 180px"
          @keyup.enter="onSearch"
        />
        <div class="range-group">
          <span class="range-label">总份额</span>
          <el-input-number v-model="query.minShares" :controls="false" :precision="2" placeholder="最小份额" style="width: 105px" />
          <span class="range-sep">~</span>
          <el-input-number v-model="query.maxShares" :controls="false" :precision="2" placeholder="最大份额" style="width: 105px" />
        </div>
        <div class="range-group">
          <span class="range-label">浮动盈亏(元)</span>
          <el-input-number v-model="query.minProfitYuan" :controls="false" :precision="2" placeholder="下限(元)" style="width: 105px" />
          <span class="range-sep">~</span>
          <el-input-number v-model="query.maxProfitYuan" :controls="false" :precision="2" placeholder="上限(元)" style="width: 105px" />
        </div>
        <div class="range-group">
          <span class="range-label">盈亏比例(%)</span>
          <el-input-number v-model="query.minProfitRate" :controls="false" :precision="2" placeholder="下限%" style="width: 90px" />
          <span class="range-sep">~</span>
          <el-input-number v-model="query.maxProfitRate" :controls="false" :precision="2" placeholder="上限%" style="width: 90px" />
        </div>
        <el-button type="primary" @click="onSearch">查询</el-button>
        <el-button @click="onReset">重置</el-button>
      </div>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="customerName" label="客户" min-width="96" show-overflow-tooltip />
        <el-table-column prop="productCode" label="代码" width="68" />
        <el-table-column prop="productName" label="产品" min-width="116" show-overflow-tooltip />
        <el-table-column label="总份额" width="98" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as HoldingRow).shares) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="在途冻结" width="92" align="right">
          <template #default="{ row }">
            <span
              class="num"
              :style="Number((row as HoldingRow).frozenShares || 0) > 0 ? 'color: #d97706; font-weight: 600' : 'color: var(--text-3)'"
            >
              {{ fmt((row as HoldingRow).frozenShares || 0) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="可用份额" width="98" align="right">
          <template #default="{ row }">
            <span class="num" style="font-weight: 600">
              {{ fmt((row as HoldingRow).availableShares ?? (row as HoldingRow).shares) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="最新净值" width="80" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmt((row as HoldingRow).nav, 4) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="市值（元）" width="108" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as HoldingRow).marketValue) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="持仓成本（元）" width="110" align="right">
          <template #default="{ row }">
            <span class="num">{{ fmtMoney((row as HoldingRow).costAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="浮动盈亏" width="100" align="right">
          <template #default="{ row }">
            <span class="num" :class="Number((row as HoldingRow).profit) >= 0 ? 'up' : 'down'">
              {{ Number((row as HoldingRow).profit) > 0 ? '+' : '' }}{{ fmtMoney((row as HoldingRow).profit) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="盈亏比例" width="86" align="right">
          <template #default="{ row }">
            <span class="num" :class="Number((row as HoldingRow).profitRate) >= 0 ? 'up' : 'down'">
              <el-icon v-if="Number((row as HoldingRow).profitRate) >= 0" :size="11"><ArrowUp /></el-icon>
              <el-icon v-else :size="11"><ArrowDown /></el-icon>
              {{ Number((row as HoldingRow).profitRate) > 0 ? '+' : '' }}{{ fmt((row as HoldingRow).profitRate) }}%
            </span>
          </template>
        </el-table-column>
        <el-table-column label="默认分红方式" width="110" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="(row as HoldingRow).dividendMethod === 1 ? 'warning' : 'info'" effect="plain">
              {{ (row as HoldingRow).dividendMethod === 1 ? '红利再投' : '现金分红' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="userStore.hasPerm('dividend:save')" label="操作" width="112" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="onToggleDividendMethod(row as HoldingRow)">
              变更分红方式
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
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.tip-bar {
  margin-bottom: 12px;
  padding: 8px 14px;
  border-radius: 8px;
  background: var(--surface-2);
  border: 1px solid var(--border);
  color: var(--text-2);
  font-size: 11.5px;
}

.filter-card {
  padding: 12px 16px;
  margin-bottom: 14px;
}

.filter-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
}

.range-group {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.range-label {
  font-size: 12px;
  color: var(--text-2);
  white-space: nowrap;
}

.range-sep {
  color: var(--text-3);
  font-size: 12px;
}
</style>
