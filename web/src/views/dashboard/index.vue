<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import * as echarts from 'echarts'
import { ArrowDown, ArrowUp } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import {
  getNavTrend,
  getProductDistribution,
  getPurchaseRedeem,
  getRecentEvents,
  getSummary,
  type DashboardSummary,
  type RecentEvent,
} from '@/api/dashboard'
import {
  CHART_AXIS_COLOR,
  CHART_GRID_LINE_COLOR,
  CHART_TOOLTIP_STYLE,
  INSTITUTIONAL_CHART_COLORS,
} from '@/styles/chart-theme'
import { fenToYuan, fenToYuanNumber } from '@/utils/money'
import { getTradeDateInfo, type TradeDateInfo } from '@/api/system'
import { subscribeRealtimeSse, type SseSubscription } from '@/api/realtime'

const userStore = useUserStore()
const router = useRouter()

const summary = ref<DashboardSummary | null>(null)
const tradeInfo = ref<TradeDateInfo | null>(null)
const events = ref<RecentEvent[]>([])
const charts: echarts.ECharts[] = []
let eventsTimer: number | undefined
let sseSub: SseSubscription | null = null

const NAV_LINE_COLORS = [
  ...INSTITUTIONAL_CHART_COLORS,
  '#0F766E',
  '#7C3AED',
]

async function loadEvents() {
  try {
    events.value = await getRecentEvents()
  } catch {
    // 轮询失败静默保留上次状态
  }
}

const EVENT_TYPE_LABELS: Record<string, string> = {
  purchase: '申购',
  redeem: '赎回',
  settle: '清算',
}
const EVENT_TYPE_CLASS: Record<string, string> = {
  purchase: 'purchase',
  redeem: 'redeem',
  settle: 'reinvest',
}

const todoTotal = computed(
  () =>
    (summary.value?.todoPayBills || 0) +
    (summary.value?.todoRedeemBills || 0) +
    (summary.value?.todoShareConfirm || 0) +
    (summary.value?.todoRegister || 0) +
    (summary.value?.todoDividend || 0),
)

const todayLabel = computed(() => {
  if (tradeInfo.value) {
    return tradeInfo.value.tradingDay
      ? `${tradeInfo.value.baseDate} · 开市交易`
      : `${tradeInfo.value.baseDate}（顺延至 ${tradeInfo.value.applyDate}）`
  }
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
})

function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '--'
  return fenToYuan(v)
}

function handleResize() {
  charts.forEach((c) => c.resize())
}

function render() {
  renderNavTrend()
  renderBar()
  renderPie()
}

function renderNavTrend() {
  const el = document.getElementById('chart-nav')
  if (!el) return
  const chart = echarts.init(el)
  charts.push(chart)
  getNavTrend({ mode: 'top10', limit: 10 }).then((resp) => {
    const series = resp.series || []
    const dates = resp.dates || []
    chart.setOption({
      grid: { left: 48, right: 14, top: 44, bottom: 26 },
      legend: {
        type: 'scroll',
        top: 0,
        left: 0,
        right: 0,
        itemWidth: 10,
        itemHeight: 3,
        itemGap: 10,
        textStyle: { fontSize: 10.5, color: CHART_AXIS_COLOR },
      },
      tooltip: {
        trigger: 'axis',
        confine: true,
        ...CHART_TOOLTIP_STYLE,
        axisPointer: { type: 'cross', lineStyle: { color: '#94A3B8', type: 'dashed' } },
      },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: dates.map((d) => (d && d.length >= 10 ? d.slice(5) : d)),
        axisLine: { lineStyle: { color: CHART_GRID_LINE_COLOR } },
        axisLabel: { fontSize: 10.5, color: CHART_AXIS_COLOR },
      },
      yAxis: {
        type: 'value',
        scale: true,
        splitLine: { lineStyle: { type: 'dashed', color: CHART_GRID_LINE_COLOR } },
        axisLabel: {
          fontSize: 10.5,
          color: CHART_AXIS_COLOR,
          formatter: (v: number) => v.toFixed(4),
        },
      },
      series: series.map((s, i) => ({
        name: s.productName,
        type: 'line',
        smooth: 0.15,
        connectNulls: true,
        symbol: 'circle',
        symbolSize: 4,
        data: s.navs.map((v) => (v === null || v === undefined ? null : Number(v))),
        lineStyle: { width: 2, color: NAV_LINE_COLORS[i % NAV_LINE_COLORS.length] },
        itemStyle: { color: NAV_LINE_COLORS[i % NAV_LINE_COLORS.length] },
      })),
    })
  })
}

function renderBar() {
  const el = document.getElementById('chart-bar')
  if (!el) return
  const chart = echarts.init(el)
  charts.push(chart)
  getPurchaseRedeem().then((series) => {
    chart.setOption({
      grid: { left: 66, right: 14, top: 40, bottom: 26 },
      legend: {
        type: 'scroll',
        top: 0,
        left: 0,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { fontSize: 11, color: CHART_AXIS_COLOR },
      },
      tooltip: {
        trigger: 'axis',
        ...CHART_TOOLTIP_STYLE,
        axisPointer: { type: 'shadow' },
      },
      xAxis: {
        type: 'category',
        data: series[0]?.dates.map((d) => d.slice(5)) || [],
        axisLine: { lineStyle: { color: CHART_GRID_LINE_COLOR } },
        axisLabel: { fontSize: 10.5, color: CHART_AXIS_COLOR },
      },
      yAxis: {
        type: 'value',
        splitLine: { lineStyle: { type: 'dashed', color: CHART_GRID_LINE_COLOR } },
        axisLabel: { fontSize: 10.5, color: CHART_AXIS_COLOR },
      },
      series: [
        {
          name: '申购',
          type: 'bar',
          barMaxWidth: 16,
          itemStyle: { color: '#1D4ED8', borderRadius: [2, 2, 0, 0] },
          data: series.find((s) => s.name === '申购')?.values.map(fenToYuanNumber) || [],
        },
        {
          name: '赎回',
          type: 'bar',
          barMaxWidth: 16,
          itemStyle: { color: '#B4781E', borderRadius: [2, 2, 0, 0] },
          data: series.find((s) => s.name === '赎回')?.values.map(fenToYuanNumber) || [],
        },
      ],
    })
  })
}

function renderPie() {
  const el = document.getElementById('chart-pie')
  if (!el) return
  const chart = echarts.init(el)
  charts.push(chart)
  getProductDistribution().then((items) => {
    const nonZero = items.filter((it) => Number(it.value) > 0)
    const chartData = nonZero.length > 0 ? nonZero : items
    chart.setOption({
      tooltip: {
        trigger: 'item',
        ...CHART_TOOLTIP_STYLE,
        formatter: (p: { name?: string; value?: number; percent?: number; data?: { productCount?: number } }) =>
          `${p.name}<br/>规模：¥${fenToYuan(p.value || 0)}<br/>占比：${(p.percent ?? 0).toFixed(2)}%（${p.data?.productCount ?? 0} 只）`,
      },
      legend: {
        type: 'scroll',
        bottom: 0,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { fontSize: 11, color: CHART_AXIS_COLOR },
      },
      series: [
        {
          type: 'pie',
          radius: ['40%', '74%'],
          center: ['50%', '43%'],
          itemStyle: { borderColor: '#FFFFFF', borderWidth: 2 },
          label: {
            position: 'inside',
            fontSize: 10.5,
            fontWeight: 600,
            color: '#FFFFFF',
            formatter: (p: { name?: string; percent?: number }) =>
              p.percent && p.percent >= 8 ? `${p.name}\n${p.percent.toFixed(1)}%` : '',
          },
          labelLine: { show: false },
          data: chartData.map((it, i) => ({
            name: it.name,
            value: Number(it.value),
            productCount: it.productCount || 0,
            itemStyle: { color: INSTITUTIONAL_CHART_COLORS[i % INSTITUTIONAL_CHART_COLORS.length] },
          })),
        },
      ],
    })
  })
}

onMounted(async () => {
  getTradeDateInfo().then((res) => { tradeInfo.value = res }).catch(() => {})
  summary.value = await getSummary()
  await nextTick()
  render()
  loadEvents()
  eventsTimer = window.setInterval(loadEvents, 30000)
  sseSub = subscribeRealtimeSse({
    onEvent(ev) {
      const mappedType = ev.topic === 'SETTLE' ? 'settle' : ev.eventType?.includes('REDEEM') ? 'redeem' : 'purchase'
      const next: RecentEvent = {
        time: ev.createTime,
        text: `${ev.title}${ev.detail ? ` · ${ev.detail}` : ''}`,
        type: mappedType,
      }
      events.value = [next, ...events.value].slice(0, 12)
      getSummary().then((s) => (summary.value = s)).catch(() => {})
    },
  })
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  charts.forEach((c) => c.dispose())
  if (eventsTimer) window.clearInterval(eventsTimer)
  sseSub?.close()
})
</script>

<template>
  <div class="dashboard">
    <!-- 顶部运营指令条 -->
    <div class="ops-strip card">
      <div class="ops-left">
        <span class="ops-badge" :class="{ closed: tradeInfo && !tradeInfo.tradingDay }">
          {{ tradeInfo ? (tradeInfo.tradingDay ? '正常交易日' : '休市顺延') : '交易日加载中' }}
        </span>
        <span class="ops-title">机构资管运营总览</span>
        <span class="ops-meta mono">操作员：{{ userStore.nickname || userStore.username }} · {{ todayLabel }} · T+1 清算核对正常</span>
      </div>
      <div class="ops-actions">
        <el-button v-if="userStore.hasPerm('trade:save')" type="primary" size="small" @click="router.push('/trade')">
          交易建单
        </el-button>
        <el-button v-if="userStore.hasPerm('settle:query')" size="small" @click="router.push('/settlement')">
          资金清算
        </el-button>
        <el-button v-if="userStore.hasPerm('ta:confirm')" size="small" @click="router.push('/ta')">
          TA 确认登记
        </el-button>
      </div>
    </div>

    <!-- 4 栏核心金融 KPI -->
    <div class="kpi-row">
      <div class="kpi-card card accent-gold">
        <div class="kpi-head">
          <span class="kpi-label">资产管理规模 AUM（元）</span>
          <span class="kpi-tag">在管净值</span>
        </div>
        <div class="kpi-value num gold">{{ fmtMoney(summary?.totalScale) }}</div>
      </div>

      <div class="kpi-card card accent-up">
        <div class="kpi-head">
          <span class="kpi-label">今日申购金额（元）</span>
          <span class="kpi-tag up-tag">资金流入</span>
        </div>
        <div class="kpi-value num up">
          <el-icon v-if="Number(summary?.todayPurchase) > 0" :size="15"><ArrowUp /></el-icon>
          {{ fmtMoney(summary?.todayPurchase) }}
        </div>
      </div>

      <div class="kpi-card card accent-down">
        <div class="kpi-head">
          <span class="kpi-label">今日赎回金额（元）</span>
          <span class="kpi-tag down-tag">资金流出</span>
        </div>
        <div class="kpi-value num down">
          <el-icon v-if="Number(summary?.todayRedeem) > 0" :size="15"><ArrowDown /></el-icon>
          {{ fmtMoney(summary?.todayRedeem) }}
        </div>
      </div>

      <div class="kpi-card card accent-blue">
        <div class="kpi-head">
          <span class="kpi-label">待处理作业（笔）</span>
          <span class="kpi-tag">跨岗待办</span>
        </div>
        <div class="kpi-value num blue">{{ todoTotal }}</div>
      </div>
    </div>

    <!-- 3 栏市场与运营图表 -->
    <div class="grid-3">
      <div class="card block">
        <div class="card-head">
          <span class="card-title">单位净值走势</span>
          <div class="head-right">
            <span class="card-sub">净值前 10 产品 · 近 90 日</span>
            <button type="button" class="more-btn" @click="router.push('/dashboard/nav-trend')">更多 →</button>
          </div>
        </div>
        <div id="chart-nav" class="chart" />
      </div>
      <div class="card block">
        <div class="card-head">
          <span class="card-title">近 7 日申赎对比（元）</span>
          <span class="card-sub">日度交易聚合</span>
        </div>
        <div id="chart-bar" class="chart" />
      </div>
      <div class="card block">
        <div class="card-head">
          <span class="card-title">产品规模分布</span>
          <span class="card-sub">按产品类型占比</span>
        </div>
        <div id="chart-pie" class="chart" />
      </div>
    </div>

    <!-- 下方 2 栏：待办队列 + 实时流转记录 -->
    <div class="bottom-grid">
      <div class="card panel-card">
        <div class="card-head">
          <span class="card-title">运营待办队列</span>
          <span class="card-sub">{{ summary?.todos?.length || 0 }} 类待处理</span>
        </div>
        <el-empty
          v-if="!summary?.todos?.length"
          description="全部运营队列已清零"
          :image-size="56"
        />
        <div v-else class="todo-list">
          <button v-for="todo in summary.todos" :key="todo.title" class="todo-item" @click="router.push(todo.target)">
            <div class="todo-main">
              <div class="todo-title">{{ todo.title }}</div>
              <div class="todo-desc">{{ todo.desc }}</div>
            </div>
            <span class="todo-go">处理 →</span>
          </button>
        </div>
      </div>

      <div class="card panel-card">
        <div class="card-head">
          <span class="card-title">交易与清算实时动态</span>
          <span class="card-sub">30s 自动刷新</span>
        </div>
        <el-empty v-if="!events.length" description="暂无交易动态" :image-size="56" />
        <div v-else class="events-list">
          <div v-for="(ev, i) in events" :key="i" class="event-item">
            <span class="biz-tag" :class="EVENT_TYPE_CLASS[ev.type]">
              {{ EVENT_TYPE_LABELS[ev.type] }}
            </span>
            <span class="event-text">{{ ev.text }}</span>
            <span class="event-time mono">{{ ev.time?.replace('T', ' ') }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ops-strip {
  padding: 11px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.ops-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.ops-badge {
  font-size: 11px;
  font-weight: 600;
  color: var(--down);
  background: var(--down-bg);
  border: 1px solid rgba(17, 130, 73, 0.22);
  padding: 1px 8px;
  border-radius: 3px;
}

.ops-badge.closed {
  color: #b45309;
  background: #fef3c7;
  border-color: rgba(180, 83, 9, 0.25);
}

.ops-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-1);
}

.ops-meta {
  font-size: 11.5px;
  color: var(--text-3);
}

.ops-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.kpi-row {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.kpi-card {
  min-width: 0;
  padding: 14px 16px;
  border-left: 3px solid var(--border-strong);
}

.kpi-card.accent-gold {
  border-left-color: var(--gold-500);
}
.kpi-card.accent-up {
  border-left-color: var(--up);
}
.kpi-card.accent-down {
  border-left-color: var(--down);
}
.kpi-card.accent-blue {
  border-left-color: var(--blue-600);
}

.kpi-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.kpi-label {
  font-size: 12px;
  color: var(--text-2);
  font-weight: 500;
  white-space: nowrap;
}

.kpi-tag {
  flex-shrink: 0;
  white-space: nowrap;
  font-size: 10.5px;
  color: var(--text-3);
  background: var(--surface-2);
  border: 1px solid var(--border);
  padding: 0 6px;
  border-radius: 3px;
}

.kpi-tag.up-tag {
  color: var(--up);
  background: var(--up-bg);
  border-color: rgba(207, 34, 46, 0.16);
}

.kpi-tag.down-tag {
  color: var(--down);
  background: var(--down-bg);
  border-color: rgba(17, 130, 73, 0.16);
}

.kpi-value {
  font-size: clamp(17px, 1.45vw, 22px);
  font-weight: 700;
  margin-top: 8px;
  display: flex;
  align-items: center;
  gap: 4px;
  letter-spacing: -0.2px;
  white-space: nowrap;
}

.kpi-value.gold {
  color: var(--gold-500);
}
.kpi-value.blue {
  color: var(--blue-600);
}

.grid-3 {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.block,
.panel-card {
  min-width: 0;
  padding: 14px 16px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 10px;
  margin-bottom: 10px;
  border-bottom: 1px solid var(--border);
}

.head-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card-sub {
  font-size: 11px;
  color: var(--text-3);
}

.more-btn {
  border: none;
  background: transparent;
  padding: 0;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--blue-600);
  cursor: pointer;
}

.more-btn:hover {
  text-decoration: underline;
}

.chart {
  width: 100%;
  height: 230px;
}

.bottom-grid {
  margin-top: 12px;
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
  gap: 12px;
}

.todo-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.todo-item {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  text-align: left;
  border: 1px solid var(--border);
  border-left: 3px solid var(--blue-600);
  background: var(--surface-2);
  border-radius: var(--radius-s);
  padding: 10px 12px;
  cursor: pointer;
  transition: background 0.15s, border-color 0.15s;
}

.todo-item:hover {
  border-color: var(--blue-600);
  background: var(--blue-50);
}

.todo-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-1);
}

.todo-desc {
  font-size: 11.5px;
  color: var(--text-2);
  margin-top: 2px;
}

.todo-go {
  flex-shrink: 0;
  font-size: 11.5px;
  color: var(--blue-600);
  font-weight: 600;
}

.events-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 272px;
  overflow: auto;
}

.event-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 10px;
  border-radius: var(--radius-s);
  background: var(--surface-2);
  border: 1px solid transparent;
}

.event-item:hover {
  border-color: var(--border);
  background: var(--surface-hover);
}

.event-text {
  flex: 1;
  font-size: 12px;
  color: var(--text-1);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.event-time {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--text-3);
}

@media (max-width: 1180px) {
  .kpi-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 1024px) {
  .grid-3,
  .bottom-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
