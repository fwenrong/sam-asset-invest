<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts'
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import {
  getNavProducts,
  getNavTrend,
  type NavProductOption,
  type NavTrendResp,
} from '@/api/dashboard'
import { syncNav } from '@/api/product'
import {
  CHART_AXIS_COLOR,
  CHART_GRID_LINE_COLOR,
  CHART_TOOLTIP_STYLE,
  INSTITUTIONAL_CHART_COLORS,
} from '@/styles/chart-theme'

const router = useRouter()
const userStore = useUserStore()

const LINE_COLORS = [
  ...INSTITUTIONAL_CHART_COLORS,
  '#0F766E',
  '#7C3AED',
  '#BE123C',
  '#D97706',
  '#0369A1',
  '#4F46E5',
]

function daysAgoStr(days: number): string {
  const d = new Date()
  d.setDate(d.getDate() - days)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

const filter = reactive({
  mode: 'top10' as 'top10' | 'all' | 'custom',
  productIds: [] as string[],
  dateRange: [daysAgoStr(89), daysAgoStr(0)] as [string, string],
  preset: '90d' as '7d' | '30d' | '90d' | 'ytd' | 'all' | 'custom',
})

const options = ref<NavProductOption[]>([])
const trend = ref<NavTrendResp | null>(null)
const loading = ref(false)
const syncing = ref(false)
let chart: echarts.ECharts | null = null

const headerSummary = computed(() => {
  const d = trend.value
  if (!d) return ''
  const scope =
    d.mode === 'custom'
      ? `指定产品（共 ${d.displayedCount} 只）`
      : d.mode === 'all'
        ? `全部产品（${d.displayedCount} / ${d.totalProductCount} 只）`
        : `净值最高 Top ${d.displayedCount}（库内共 ${d.totalProductCount} 只）`
  return `${scope} · 区间 ${d.startDate} ~ ${d.endDate}`
})

function applyPreset(p: '7d' | '30d' | '90d' | 'ytd' | 'all') {
  filter.preset = p
  const end = daysAgoStr(0)
  if (p === '7d') {
    filter.dateRange = [daysAgoStr(6), end]
  } else if (p === '30d') {
    filter.dateRange = [daysAgoStr(29), end]
  } else if (p === '90d') {
    filter.dateRange = [daysAgoStr(89), end]
  } else if (p === 'ytd') {
    filter.dateRange = [`${new Date().getFullYear()}-01-01`, end]
  } else {
    filter.dateRange = ['2020-01-01', end]
  }
  loadChart()
}

function onModeChange(val: string | number | boolean | undefined) {
  if (val !== 'custom') {
    filter.productIds = []
  }
  if (val !== 'custom' || filter.productIds.length > 0) {
    loadChart()
  }
}

function onProductsChange(ids: string[]) {
  if (ids.length > 0) {
    filter.mode = 'custom'
  }
}

async function loadChart() {
  const el = document.getElementById('nav-detail-chart')
  if (!el) return
  if (!chart) {
    chart = echarts.init(el)
  }
  loading.value = true
  try {
    const [startDate, endDate] = filter.dateRange || []
    const resp = await getNavTrend({
      mode: filter.mode,
      productIds: filter.mode === 'custom' && filter.productIds.length > 0 ? filter.productIds : undefined,
      startDate: startDate || undefined,
      endDate: endDate || undefined,
      limit: filter.mode === 'top10' ? 10 : undefined,
    })
    trend.value = resp

    const series = resp.series || []
    const dates = resp.dates || []
    chart.setOption(
      {
        grid: { left: 56, right: 20, top: 56, bottom: dates.length > 10 ? 52 : 30 },
        legend: {
          type: 'scroll',
          top: 0,
          left: 0,
          right: 0,
          itemWidth: 14,
          itemHeight: 3,
          itemGap: 12,
          textStyle: { fontSize: 11.5, color: CHART_AXIS_COLOR },
        },
        tooltip: {
          trigger: 'axis',
          confine: true,
          ...CHART_TOOLTIP_STYLE,
          axisPointer: { type: 'cross', lineStyle: { color: '#94A3B8', type: 'dashed' } },
        },
        dataZoom:
          dates.length > 10
            ? [{ type: 'inside' }, { type: 'slider', height: 18, bottom: 6 }]
            : [],
        xAxis: {
          type: 'category',
          boundaryGap: false,
          data: dates,
          axisLine: { lineStyle: { color: CHART_GRID_LINE_COLOR } },
          axisLabel: { fontSize: 11, color: CHART_AXIS_COLOR },
        },
        yAxis: {
          type: 'value',
          scale: true,
          splitLine: { lineStyle: { type: 'dashed', color: CHART_GRID_LINE_COLOR } },
          axisLabel: {
            fontSize: 11,
            color: CHART_AXIS_COLOR,
            formatter: (v: number) => v.toFixed(4),
          },
        },
        graphic:
          dates.length === 0
            ? [
                {
                  type: 'text',
                  left: 'center',
                  top: 'middle',
                  style: { text: '所选条件在当前日期范围内暂无净值数据', fill: '#94A3B8', fontSize: 14 },
                },
              ]
            : [],
        series: series.map((s, i) => ({
          name: `${s.productCode} ${s.productName}`,
          type: 'line',
          smooth: 0.15,
          connectNulls: true,
          symbol: 'circle',
          symbolSize: dates.length <= 20 ? 5 : 3,
          data: s.navs.map((v) => (v === null || v === undefined ? null : Number(v))),
          lineStyle: { width: 2, color: LINE_COLORS[i % LINE_COLORS.length] },
          itemStyle: { color: LINE_COLORS[i % LINE_COLORS.length] },
        })),
      },
      true,
    )
  } finally {
    loading.value = false
  }
}

async function onSyncLatest() {
  syncing.value = true
  try {
    const r = await syncNav()
    ElMessage.success(`净值同步完成：新增 ${r.synced} 条，跳过 ${r.skipped} 只产品`)
    options.value = await getNavProducts().catch(() => options.value)
    await loadChart()
  } finally {
    syncing.value = false
  }
}

function handleResize() {
  chart?.resize()
}

onMounted(async () => {
  options.value = await getNavProducts().catch(() => [])
  await nextTick()
  await loadChart()
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  chart?.dispose()
})
</script>

<template>
  <div class="nav-page">
    <div class="card header-bar">
      <div class="header-left">
        <el-button size="small" :icon="ArrowLeft" @click="router.push('/dashboard')">返回工作台</el-button>
        <span class="page-title">产品单位净值走势查询</span>
        <span v-if="headerSummary" class="header-sub mono">{{ headerSummary }}</span>
      </div>
      <div class="header-right">
        <el-button
          v-if="userStore.hasPerm('product:nav')"
          size="small"
          type="success"
          plain
          :loading="syncing"
          @click="onSyncLatest"
        >
          同步最新净值
        </el-button>
      </div>
    </div>

    <div class="card filter-card">
      <div class="filter-row">
        <el-radio-group v-model="filter.mode" @change="onModeChange">
          <el-radio-button value="top10">净值最高 Top 10</el-radio-button>
          <el-radio-button value="all">全部产品</el-radio-button>
          <el-radio-button value="custom">指定产品</el-radio-button>
        </el-radio-group>

        <el-select
          v-model="filter.productIds"
          multiple
          filterable
          collapse-tags
          collapse-tags-tooltip
          clearable
          placeholder="搜索并选择指定产品（支持多选对比）"
          style="width: 340px"
          @change="onProductsChange"
        >
          <el-option
            v-for="p in options"
            :key="p.id"
            :label="`${p.productCode} ${p.productName} · ${p.typeName || ''} (${p.nav ? Number(p.nav).toFixed(4) : '—'})`"
            :value="p.id"
          />
        </el-select>

        <div class="preset-group">
          <button
            v-for="it in [
              { k: '7d', l: '近7天' },
              { k: '30d', l: '近30天' },
              { k: '90d', l: '近90天' },
              { k: 'ytd', l: '今年来' },
              { k: 'all', l: '全部' },
            ]"
            :key="it.k"
            type="button"
            class="preset-btn"
            :class="{ active: filter.preset === it.k }"
            @click="applyPreset(it.k as '7d' | '30d' | '90d' | 'ytd' | 'all')"
          >
            {{ it.l }}
          </button>
        </div>

        <el-date-picker
          v-model="filter.dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          :clearable="false"
          style="width: 245px"
          @change="filter.preset = 'custom'"
        />

        <el-button type="primary" :icon="Refresh" :loading="loading" @click="loadChart">更新查询</el-button>
      </div>
    </div>

    <div class="card chart-card">
      <div id="nav-detail-chart" v-loading="loading" class="detail-chart" />
    </div>

    <div class="card table-card">
      <div class="card-head">
        <span class="card-title">区间净值表现明细</span>
        <span class="card-sub">按最新单位净值降序排列（{{ trend?.series?.length || 0 }} 只产品）</span>
      </div>
      <el-table v-loading="loading" :data="trend?.series || []" stripe size="small">
        <el-table-column type="index" label="#" width="50" />
        <el-table-column prop="productCode" label="产品代码" width="100" />
        <el-table-column prop="productName" label="产品名称" min-width="200" show-overflow-tooltip />
        <el-table-column prop="productTypeName" label="产品类型" width="100" />
        <el-table-column label="最新单位净值" width="130" align="right">
          <template #default="{ row }">
            <span class="num">{{ row.latestNav ? Number(row.latestNav).toFixed(4) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="latestNavDate" label="最新净值日期" width="130" />
        <el-table-column label="区间涨跌幅" width="120" align="right">
          <template #default="{ row }">
            <span
              class="num"
              :class="Number(row.changePct) > 0 ? 'up' : Number(row.changePct) < 0 ? 'down' : ''"
            >
              {{ Number(row.changePct) >= 0 ? '+' : '' }}{{ Number(row.changePct || 0).toFixed(2) }}%
            </span>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.nav-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.header-bar,
.filter-card,
.chart-card,
.table-card {
  padding: 14px 16px;
}

.header-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.page-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--text-1);
}

.header-sub {
  font-size: 12px;
  color: var(--text-3);
}

.filter-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.preset-group {
  display: flex;
  gap: 4px;
}

.preset-btn {
  border: 1px solid var(--border);
  background: var(--surface-1);
  color: var(--text-2);
  font-size: 12px;
  padding: 5px 10px;
  border-radius: 4px;
  cursor: pointer;
}

.preset-btn.active {
  border-color: var(--blue-600);
  background: var(--blue-50);
  color: var(--blue-600);
  font-weight: 600;
}

.detail-chart {
  width: 100%;
  height: 380px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 10px;
  margin-bottom: 10px;
  border-bottom: 1px solid var(--border);
}

.card-sub {
  font-size: 11px;
  color: var(--text-3);
}
</style>
