<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Calendar } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import {
  getCalendarMonthDays,
  getCalendarSyncLogs,
  getCalendarYearSummary,
  initCalendarYear,
  syncCalendarYear,
  updateCalendarDay,
  type TradeCalendarDay,
  type TradeCalendarSyncLog,
  type TradeCalendarYearSummary,
} from '@/api/system'

const userStore = useUserStore()
const canSave = computed(() => userStore.hasPerm('system:calendar:save'))

const now = new Date()
const selectedYear = ref<number>(now.getFullYear())
const selectedMonth = ref<number>(now.getMonth() + 1)

const yearOptions = computed(() => {
  const base = now.getFullYear()
  const years: number[] = []
  for (let y = base - 2; y <= base + 3; y++) {
    years.push(y)
  }
  return years
})

const WEEK_HEADERS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const TRIGGER_LABELS: Record<string, string> = {
  cron: '定时调度',
  bootstrap: '启动引导',
  manual: '手工同步',
}

const loading = ref(false)
const syncing = ref(false)
const initializing = ref(false)
const monthDays = ref<TradeCalendarDay[]>([])
const summary = ref<TradeCalendarYearSummary | null>(null)
const syncLogs = ref<TradeCalendarSyncLog[]>([])

const todayStr = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`

/** 生成带前导空白格的 7 列月历网格 */
const calendarCells = computed(() => {
  const days = monthDays.value
  if (days.length === 0) return []
  const firstDow = days[0].dayOfWeek // 1..7
  const leadingEmpty = Array.from({ length: firstDow - 1 }, (_, i) => ({
    key: `empty-${i}`,
    empty: true as const,
  }))
  const dayCells = days.map((d) => ({
    key: d.calDate,
    empty: false as const,
    day: d,
    dateNum: Number(d.calDate.slice(8, 10)),
  }))
  return [...leadingEmpty, ...dayCells]
})

async function loadAll() {
  loading.value = true
  try {
    const [days, sum, logs] = await Promise.all([
      getCalendarMonthDays(selectedYear.value, selectedMonth.value),
      getCalendarYearSummary(selectedYear.value),
      getCalendarSyncLogs(selectedYear.value, 12),
    ])
    monthDays.value = days
    summary.value = sum
    syncLogs.value = logs
  } finally {
    loading.value = false
  }
}

async function loadMonthOnly() {
  loading.value = true
  try {
    monthDays.value = await getCalendarMonthDays(selectedYear.value, selectedMonth.value)
  } finally {
    loading.value = false
  }
}

watch(selectedYear, () => {
  loadAll()
})

watch(selectedMonth, () => {
  loadMonthOnly()
})

async function onInitYear() {
  await ElMessageBox.confirm(
    `将为 ${selectedYear.value} 年补齐全部自然日并默认置为「非交易日」（已存在的日期不会覆盖）。确认执行？`,
    '初始化年度日历',
    { type: 'info' },
  )
  initializing.value = true
  try {
    const res = await initCalendarYear(selectedYear.value)
    ElMessage.success(`${res.year} 年初始化完成，新增自然日 ${res.inserted} 条（均为非交易日）`)
    await loadAll()
  } finally {
    initializing.value = false
  }
}

async function onSyncYear(force = false) {
  syncing.value = true
  try {
    const res = await syncCalendarYear(selectedYear.value, force)
    if (res.success) {
      ElMessage.success(res.message)
    } else {
      ElMessage.warning(res.message)
    }
    await loadAll()
  } finally {
    syncing.value = false
  }
}

/* ---------- 人工编辑单日 ---------- */
const editVisible = ref(false)
const editSaving = ref(false)
const editForm = reactive({
  calDate: '',
  isTrading: 0,
  remark: '',
  source: '',
})

function openEditDay(day: TradeCalendarDay) {
  if (!canSave.value) return
  editForm.calDate = day.calDate
  editForm.isTrading = day.isTrading
  editForm.remark = day.remark || ''
  editForm.source = day.source
  editVisible.value = true
}

async function saveEditDay() {
  editSaving.value = true
  try {
    await updateCalendarDay({
      calDate: editForm.calDate,
      isTrading: editForm.isTrading,
      remark: editForm.remark.trim() || undefined,
    })
    ElMessage.success(`${editForm.calDate} 已更新为${editForm.isTrading === 1 ? '交易日' : '非交易日'}`)
    editVisible.value = false
    await loadAll()
  } finally {
    editSaving.value = false
  }
}

function dayMarks(d: TradeCalendarDay): string[] {
  const tags: string[] = []
  if (d.isLastYear === 1) tags.push('年末')
  else if (d.isLastQuarter === 1) tags.push('季末')
  else if (d.isLastMonth === 1) tags.push('月末')
  else if (d.isLastWeek === 1) tags.push('周收')
  return tags
}

const DAY_TAG_TITLES: Record<string, string> = {
  年末: '本年最后一个交易日',
  季末: '本季度最后一个交易日',
  月末: '本月最后一个交易日',
  周收: '本周最后一个交易日',
}

onMounted(loadAll)
</script>

<template>
  <div class="calendar-page">
    <!-- 顶部筛选与同步操作栏 -->
    <div class="toolbar card">
      <div class="year-ctrl">
        <span class="ctrl-label">日历年份</span>
        <el-select v-model="selectedYear" style="width: 112px">
          <el-option v-for="y in yearOptions" :key="y" :label="`${y} 年`" :value="y" />
        </el-select>
      </div>
      <div class="month-tabs">
        <button
          v-for="m in 12"
          :key="m"
          type="button"
          class="month-tab"
          :class="{ active: selectedMonth === m }"
          @click="selectedMonth = m"
        >
          {{ m }}月
        </button>
      </div>
      <div class="toolbar-spacer" />
      <template v-if="canSave">
        <el-button :loading="initializing" @click="onInitYear">
          <el-icon style="margin-right: 4px"><Calendar /></el-icon>
          初始化整年（非交易日）
        </el-button>
        <el-button type="primary" :loading="syncing" @click="onSyncYear(false)">
          <el-icon style="margin-right: 4px"><Refresh /></el-icon>
          同步 {{ selectedYear }} 年
        </el-button>
      </template>
    </div>

    <!-- 年度统计卡片 -->
    <div class="kpi-strip">
      <div class="kpi-box card">
        <div class="kpi-label">已初始化自然日</div>
        <div class="kpi-val mono">{{ summary?.totalDays ?? 0 }} <span class="kpi-unit">天</span></div>
      </div>
      <div class="kpi-box card">
        <div class="kpi-label">开市交易日</div>
        <div class="kpi-val mono trading-color">{{ summary?.tradingDays ?? 0 }} <span class="kpi-unit">天</span></div>
      </div>
      <div class="kpi-box card">
        <div class="kpi-label">休市 / 节假日</div>
        <div class="kpi-val mono rest-color">{{ summary?.nonTradingDays ?? 0 }} <span class="kpi-unit">天</span></div>
      </div>
      <div class="kpi-box card wide">
        <div class="kpi-label">自动调度规则 · 末次同步状态</div>
        <div class="kpi-meta">
          <span class="sched-rule">每年 12 月 5 日–10 日 03:00 自动拉取次年开市日</span>
          <span
            v-if="summary?.lastSyncTime"
            class="sync-badge"
            :class="summary.lastSyncSuccess === 1 ? 'ok' : 'warn'"
          >
            {{ summary.lastSyncTime }} · {{ summary.lastSyncMessage }}
          </span>
          <span v-else class="sync-badge muted">{{ selectedYear }} 年尚无同步记录</span>
        </div>
      </div>
    </div>

    <!-- 主体：左月历网格 + 右同步日志 -->
    <div class="cal-body">
      <div class="cal-panel card" v-loading="loading">
        <div class="panel-head">
          <div class="panel-title">{{ selectedYear }} 年 {{ selectedMonth }} 月交易日历</div>
          <div class="legend">
            <span class="legend-item"><i class="swatch trading" />交易日（开市）</span>
            <span class="legend-item"><i class="swatch rest" />非交易日（休市）</span>
            <span class="legend-item"><i class="swatch manual" />人工调整</span>
            <span v-if="canSave" class="legend-hint">点击日期可手动切换开市/休市</span>
          </div>
        </div>

        <div v-if="monthDays.length === 0 && !loading" class="empty-state">
          <div class="empty-title">{{ selectedYear }} 年日历尚未初始化</div>
          <div class="empty-desc">
            请先点击「初始化整年（非交易日）」建立全年自然日骨架，或直接点击「同步 {{ selectedYear }} 年」。
          </div>
        </div>

        <div v-else class="calendar-grid">
          <div v-for="w in WEEK_HEADERS" :key="w" class="week-head">{{ w }}</div>
          <template v-for="cell in calendarCells" :key="cell.key">
            <div v-if="cell.empty" class="day-cell empty" />
            <div
              v-else
              class="day-cell"
              :class="{
                trading: cell.day.isTrading === 1,
                rest: cell.day.isTrading === 0,
                weekend: cell.day.dayOfWeek >= 6,
                today: cell.day.calDate === todayStr,
                clickable: canSave,
              }"
              @click="openEditDay(cell.day)"
            >
              <div class="day-top">
                <span class="day-num mono">{{ cell.dateNum }}</span>
                <span class="day-badge" :class="cell.day.isTrading === 1 ? 'open' : 'closed'">
                  {{ cell.day.isTrading === 1 ? '交易' : '休市' }}
                </span>
              </div>
              <div class="day-tags">
                <span
                  v-for="tag in dayMarks(cell.day)"
                  :key="tag"
                  class="mini-tag"
                  :title="DAY_TAG_TITLES[tag] || tag"
                >{{ tag }}</span>
                <span v-if="cell.day.source === 'manual'" class="mini-tag manual">人工</span>
              </div>
              <div v-if="cell.day.remark" class="day-remark" :title="cell.day.remark">{{ cell.day.remark }}</div>
            </div>
          </template>
        </div>
      </div>

      <div class="log-panel card">
        <div class="panel-head">
          <div class="panel-title">同步日志（{{ selectedYear }} 年）</div>
        </div>
        <el-table :data="syncLogs" size="small" empty-text="暂无同步记录">
          <el-table-column label="触发方式" width="82">
            <template #default="{ row }">
              <span>{{ TRIGGER_LABELS[(row as TradeCalendarSyncLog).triggerType] || (row as TradeCalendarSyncLog).triggerType }}</span>
            </template>
          </el-table-column>
          <el-table-column label="结果" width="66">
            <template #default="{ row }">
              <span class="status-pill" :class="(row as TradeCalendarSyncLog).success === 1 ? 'ok' : 'warn'">
                <span class="dot" />{{ (row as TradeCalendarSyncLog).success === 1 ? '成功' : '未就绪' }}
              </span>
            </template>
          </el-table-column>
          <el-table-column prop="tradingDays" label="开市日" width="62" align="right" />
          <el-table-column prop="message" label="说明" min-width="140" show-overflow-tooltip />
          <el-table-column prop="createTime" label="时间" width="145" />
        </el-table>
      </div>
    </div>

    <!-- 人工调整单日弹窗 -->
    <el-dialog v-model="editVisible" :title="`调整交易日 · ${editForm.calDate}`" width="420px">
      <el-form label-width="90px">
        <el-form-item label="日期">
          <span class="mono">{{ editForm.calDate }}</span>
        </el-form-item>
        <el-form-item label="日历状态">
          <el-radio-group v-model="editForm.isTrading">
            <el-radio :value="1">交易日（开市）</el-radio>
            <el-radio :value="0">非交易日（休市）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="调整备注">
          <el-input v-model="editForm.remark" placeholder="如：交易所临时休市 / 人工复核校对" maxlength="180" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="saveEditDay">保存调整</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.calendar-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.year-ctrl {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ctrl-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-2);
}

.month-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.month-tab {
  padding: 5px 10px;
  border-radius: 5px;
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--text-2);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.14s ease;
}

.month-tab:hover {
  border-color: var(--blue-500);
  color: var(--blue-600);
}

.month-tab.active {
  background: var(--blue-600);
  border-color: var(--blue-600);
  color: #fff;
  font-weight: 600;
}

.toolbar-spacer {
  flex: 1;
}

.kpi-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(150px, 1fr)) 2.2fr;
  gap: 12px;
}

.kpi-box {
  padding: 12px 16px;
}

.kpi-label {
  font-size: 11.5px;
  color: var(--text-3);
  margin-bottom: 6px;
}

.kpi-val {
  font-size: 22px;
  font-weight: 700;
  color: var(--text-1);
}

.kpi-val.trading-color {
  color: var(--blue-600);
}

.kpi-val.rest-color {
  color: var(--text-2);
}

.kpi-unit {
  font-size: 12px;
  font-weight: 400;
  color: var(--text-3);
}

.kpi-meta {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.sched-rule {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-1);
}

.sync-badge {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  width: fit-content;
}

.sync-badge.ok {
  background: var(--down-bg);
  color: var(--down);
}

.sync-badge.warn {
  background: var(--warn-bg);
  color: var(--warn);
}

.sync-badge.muted {
  background: var(--surface-2);
  color: var(--text-3);
}

.cal-body {
  display: grid;
  grid-template-columns: 1.65fr 1fr;
  gap: 12px;
  align-items: start;
}

.cal-panel,
.log-panel {
  padding: 14px 16px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}

.panel-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-1);
}

.legend {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 11.5px;
  color: var(--text-3);
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.swatch {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  display: inline-block;
}

.swatch.trading {
  background: rgba(29, 78, 216, 0.14);
  border: 1px solid rgba(29, 78, 216, 0.45);
}

.swatch.rest {
  background: var(--surface-2);
  border: 1px solid var(--border);
}

.swatch.manual {
  background: var(--warn-bg);
  border: 1px solid rgba(180, 83, 9, 0.4);
}

.legend-hint {
  color: var(--text-3);
}

.empty-state {
  padding: 46px 20px;
  text-align: center;
  color: var(--text-3);
}

.empty-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-2);
  margin-bottom: 6px;
}

.empty-desc {
  font-size: 12.5px;
}

.calendar-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
}

.week-head {
  text-align: center;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-3);
  padding: 6px 0;
  background: var(--surface-2);
  border-radius: 4px;
}

.day-cell {
  min-height: 74px;
  padding: 7px 8px;
  border-radius: 6px;
  border: 1px solid var(--border);
  background: var(--surface);
  display: flex;
  flex-direction: column;
  gap: 4px;
  transition: border-color 0.14s ease, transform 0.12s ease;
}

.day-cell.empty {
  border-color: transparent;
  background: transparent;
}

.day-cell.trading {
  background: rgba(29, 78, 216, 0.05);
  border-color: rgba(29, 78, 216, 0.24);
}

.day-cell.rest {
  background: var(--surface-2);
  color: var(--text-3);
}

.day-cell.today {
  box-shadow: inset 0 0 0 1.5px var(--blue-600);
}

.day-cell.clickable {
  cursor: pointer;
}

.day-cell.clickable:hover {
  border-color: var(--blue-500);
  transform: translateY(-1px);
}

.day-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.day-num {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}

.day-cell.rest .day-num {
  color: var(--text-3);
}

.day-badge {
  font-size: 10.5px;
  padding: 1px 5px;
  border-radius: 3px;
}

.day-badge.open {
  background: rgba(29, 78, 216, 0.12);
  color: var(--blue-600);
  font-weight: 600;
}

.day-badge.closed {
  background: rgba(100, 116, 139, 0.12);
  color: var(--text-3);
}

.day-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 3px;
}

.mini-tag {
  font-size: 10px;
  padding: 0 4px;
  border-radius: 2px;
  background: rgba(15, 118, 110, 0.12);
  color: #0f766e;
}

.mini-tag.manual {
  background: var(--warn-bg);
  color: var(--warn);
}

.day-remark {
  font-size: 10.5px;
  color: var(--text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (max-width: 1200px) {
  .kpi-strip {
    grid-template-columns: repeat(2, 1fr);
  }
  .cal-body {
    grid-template-columns: 1fr;
  }
}
</style>
