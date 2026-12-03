<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ArrowDown, ArrowUp } from '@element-plus/icons-vue'
import { getHoldingPage, type HoldingRow } from '@/api/holding'
import { fenToYuan } from '@/utils/money'

const loading = ref(false)
const rows = ref<HoldingRow[]>([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, customerId: undefined as string | undefined })

async function load() {
  loading.value = true
  try {
    const data = await getHoldingPage({ ...query })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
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
</script>

<template>
  <div>
    <div class="tip-bar">盈亏遵循国内惯例：红涨绿跌，并以 +/− 符号与百分比双重表达</div>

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
      </el-table>
      <el-pagination
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next"
        style="margin-top: 14px; justify-content: flex-end"
        @change="load"
      />
    </div>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.tip-bar {
  margin-bottom: 16px;
  padding: 8px 14px;
  border-radius: 8px;
  background: var(--surface-2);
  border: 1px solid var(--border);
  color: var(--text-2);
  font-size: 11.5px;
}
</style>
