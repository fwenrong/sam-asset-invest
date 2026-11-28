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
import { fenToYuan, fenToYuanNumber } from '@/utils/money'

const userStore = useUserStore()
const router = useRouter()

const summary = ref<DashboardSummary | null>(null)
const events = ref<RecentEvent[]>([])
const charts: echarts.ECharts[] = []
let eventsTimer: number | undefined

/** 实时动态：30s 轮询最近业务事件 */
async function loadEvents() {
  events.value = await getRecentEvents()
}

const EVENT_TYPE_LABELS: Record<string, string> = {
  purchase: '申购',
  redeem: '赎回',
  settle: '清算',
}
const EVENT_TYPE_CLASS: Record<string, string> = {
  purchase: 'purchase',
  redeem: 'redeem',
  settle: 'settle',
}

const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 9) return '早上好'
  if (hour < 12) return '上午好'
  if (hour < 14) return '中午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

/** 金额展示：后端存分，统一转元（千分位 + 2 位小数）；空值显示 -- */
function fmtMoney(v?: string | number): string {
  if (v === undefined || v === null) return '--'
  return fenToYuan(v)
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
  getNavTrend().then((series) => {
    chart.setOption({
      grid: { left: 44, right: 16, top: 30, bottom: 26 },
      legend: { top: 0, itemWidth: 14, textStyle: { fontSize: 11, color: '#5B6B84' } },
      tooltip: { trigger: 'axis' },
      xAxis: {
        type: 'category',
        data: series[0]?.dates || [],
        axisLabel: { fontSize: 10, color: '#93A1B8' },
      },
      yAxis: { type: 'value', scale: true, axisLabel: { fontSize: 10, color: '#93A1B8' } },
      series: series.map((s, i) => ({
        name: s.productName,
        type: 'line',
        smooth: true,
        symbol: 'circle',
        symbolSize: 4,
        data: s.navs.map(Number),
        lineStyle: { width: 2, color: CHART_COLORS[i % CHART_COLORS.length] },
        itemStyle: { color: CHART_COLORS[i % CHART_COLORS.length] },
      })),
    })
  })
}

const CHART_COLORS = ['#2E6BFF', '#E8A33D', '#17A45D', '#8B5CF6', '#0EA5E9', '#E5484D', '#F97316', '#64748B']

function renderBar() {
  const el = document.getElementById('chart-bar')
  if (!el) return
  const chart = echarts.init(el)
  charts.push(chart)
  getPurchaseRedeem().then((series) => {
    chart.setOption({
      grid: { left: 48, right: 16, top: 30, bottom: 26 },
      legend: { top: 0, textStyle: { fontSize: 11, color: '#5B6B84' } },
      tooltip: { trigger: 'axis' },
      xAxis: {
        type: 'category',
        data: series[0]?.dates.map((d) => d.slice(5)) || [],
        axisLabel: { fontSize: 10, color: '#93A1B8' },
      },
      yAxis: { type: 'value', axisLabel: { fontSize: 10, color: '#93A1B8' } },
      series: [
        {
          name: '申购',
          type: 'bar',
          barMaxWidth: 18,
          itemStyle: { color: '#2E6BFF', borderRadius: [4, 4, 0, 0] },
          data: series.find((s) => s.name === '申购')?.values.map(fenToYuanNumber) || [],
        },
        {
          name: '赎回',
          type: 'bar',
          barMaxWidth: 18,
          itemStyle: { color: '#8B5CF6', borderRadius: [4, 4, 0, 0] },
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
    chart.setOption({
      // 环图数据保持分（占比与单位无关），tooltip 转元展示
      tooltip: { trigger: 'item', valueFormatter: (v: number) => fenToYuan(v) },
      legend: { bottom: 0, itemWidth: 12, textStyle: { fontSize: 11, color: '#5B6B84' } },
      series: [
        {
          type: 'pie',
          radius: ['45%', '72%'],
          center: ['50%', '44%'],
          label: { fontSize: 10, color: '#5B6B84', formatter: '{b}\n{d}%' },
          data: items.map((it, i) => ({
            name: it.name,
            value: Number(it.value),
            itemStyle: { color: CHART_COLORS[i % CHART_COLORS.length] },
          })),
        },
      ],
    })
  })
}

onMounted(async () => {
  summary.value = await getSummary()
  await nextTick()
  render()
  loadEvents()
  eventsTimer = window.setInterval(loadEvents, 30000)
})

onBeforeUnmount(() => {
  charts.forEach((c) => c.dispose())
  if (eventsTimer) window.clearInterval(eventsTimer)
})
</script>

<template>
  <div class="dashboard">
    <div class="hero card">
      <div class="hero-left">
        <div class="hero-greeting">
          {{ greeting }}，{{ userStore.nickname || userStore.username }} · 欢迎回到机构金融工作台
        </div>
        <div class="hero-stats">
          <div class="hero-stat">
            <div class="hero-label">管理规模（元）</div>
            <div class="hero-value num gold">{{ fmtMoney(summary?.totalScale) }}</div>
          </div>
          <div class="hero-stat">
            <div class="hero-label">今日申购（元）</div>
            <div class="hero-value num up">
              <el-icon v-if="Number(summary?.todayPurchase) > 0" :size="16"><ArrowUp /></el-icon>
              {{ fmtMoney(summary?.todayPurchase) }}
            </div>
          </div>
          <div class="hero-stat">
            <div class="hero-label">今日赎回（元）</div>
            <div class="hero-value num down">
              <el-icon v-if="Number(summary?.todayRedeem) > 0" :size="16"><ArrowDown /></el-icon>
              {{ fmtMoney(summary?.todayRedeem) }}
            </div>
          </div>
          <div class="hero-stat">
            <div class="hero-label">待办事项</div>
            <div class="hero-value num info">
              {{
                (summary?.todoPayBills || 0) +
                (summary?.todoRedeemBills || 0) +
                (summary?.todoShareConfirm || 0) +
                (summary?.todoRegister || 0) +
                (summary?.todoDividend || 0)
              }}
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="grid-3">
      <div class="card block">
        <div class="card-title">净值走势</div>
        <div id="chart-nav" class="chart" />
      </div>
      <div class="card block">
        <div class="card-title">近 7 日申赎对比（元）</div>
        <div id="chart-bar" class="chart" />
      </div>
      <div class="card block">
        <div class="card-title">产品规模分布</div>
        <div id="chart-pie" class="chart" />
      </div>
    </div>

    <div class="bottom-grid">
      <div class="card todo-card">
        <div class="card-title">待办事项</div>
        <el-empty
          v-if="!summary?.todos?.length"
          description="全部处理完毕，没有待办事项"
          :image-size="60"
        />
        <div v-else class="todo-list">
          <button v-for="todo in summary.todos" :key="todo.title" class="todo-item" @click="router.push(todo.target)">
            <div class="todo-title">{{ todo.title }}</div>
            <div class="todo-desc">{{ todo.desc }}</div>
            <div class="todo-go">去处理 →</div>
          </button>
        </div>
      </div>

      <div class="card events-card">
        <div class="card-title">
          实时动态
          <span class="events-refresh">每 30 秒自动刷新</span>
        </div>
        <el-empty v-if="!events.length" description="暂无业务动态" :image-size="60" />
        <div v-else class="events-list">
          <div v-for="(ev, i) in events" :key="i" class="event-item">
            <span class="biz-tag" :class="EVENT_TYPE_CLASS[ev.type]">
              {{ EVENT_TYPE_LABELS[ev.type] }}
            </span>
            <span class="event-text">{{ ev.text }}</span>
            <span class="event-time num">{{ ev.time }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.hero {
  background: radial-gradient(120% 90% at 90% -20%, rgba(46, 107, 255, 0.25), transparent 55%),
    linear-gradient(135deg, var(--ink-900), var(--ink-800));
  border: none;
  color: #e6ecf5;
  padding: 26px 28px;
  border-radius: var(--radius);
}

.hero-greeting {
  font-size: 14px;
  color: rgba(230, 236, 245, 0.85);
  margin-bottom: 20px;
}

.hero-stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 24px;
}

.hero-label {
  font-size: 12px;
  color: rgba(230, 236, 245, 0.55);
}

.hero-value {
  font-size: 26px;
  font-weight: 700;
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 4px;
}

.hero-value.gold {
  color: var(--gold-500);
}
.hero-value.up {
  color: #ff8a8e;
}
.hero-value.down {
  color: #5fd9a4;
}
.hero-value.info {
  color: #9ab8ff;
}

.grid-3 {
  margin-top: 20px;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
}

.block {
  padding: 16px 18px;
}

.chart {
  width: 100%;
  height: 230px;
}

.bottom-grid {
  margin-top: 16px;
  display: grid;
  grid-template-columns: 5fr 6fr;
  gap: 16px;
}

.todo-card,
.events-card {
  padding: 16px 18px;
}

.events-refresh {
  font-size: 10.5px;
  font-weight: 400;
  color: var(--text-3);
  margin-left: 8px;
}

.events-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 260px;
  overflow: auto;
}

.event-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 8px;
  background: var(--surface-2);
}

.event-item:hover {
  background: var(--info-bg);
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

.todo-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: 12px;
}

.todo-item {
  text-align: left;
  border: 1px solid var(--border);
  background: var(--surface-2);
  border-radius: var(--radius-s);
  padding: 12px 14px;
  cursor: pointer;
  transition: all 0.15s;
}

.todo-item:hover {
  border-color: var(--blue-600);
  background: var(--info-bg);
}

.todo-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}

.todo-desc {
  font-size: 11.5px;
  color: var(--text-2);
  margin-top: 4px;
}

.todo-go {
  font-size: 11.5px;
  color: var(--blue-600);
  margin-top: 8px;
  font-weight: 600;
}
</style>
