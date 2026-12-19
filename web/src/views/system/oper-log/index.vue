<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { getOperLogPage, type OperLogRow } from '@/api/system'

const loading = ref(false)
const rows = ref<OperLogRow[]>([])
const total = ref(0)

const query = reactive({
  pageNo: 1,
  pageSize: 15,
  module: '',
  username: '',
  resultCode: undefined as number | undefined,
  keyword: '',
})

const MODULE_OPTIONS = [
  '认证安全',
  '个人中心',
  '系统用户',
  '系统角色',
  '系统菜单',
  '数据字典',
  '交易日历',
  '银行联行号',
  '客户管理',
  '产品管理',
  '交易管理',
  '资金清算',
  '份额登记',
  '分红管理',
  '双人复核',
]

const drawerVisible = ref(false)
const current = ref<OperLogRow | null>(null)

async function load() {
  loading.value = true
  try {
    const data = await getOperLogPage({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      module: query.module || undefined,
      username: query.username.trim() || undefined,
      resultCode: query.resultCode,
      keyword: query.keyword.trim() || undefined,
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

function openDetail(row: OperLogRow) {
  current.value = row
  drawerVisible.value = true
}

function formatParams(raw?: string): string {
  if (!raw) return '—'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="toolbar card">
      <el-select v-model="query.module" placeholder="业务模块" clearable style="width: 140px">
        <el-option v-for="m in MODULE_OPTIONS" :key="m" :label="m" :value="m" />
      </el-select>
      <el-input
        v-model="query.username"
        placeholder="操作账号"
        clearable
        style="width: 140px"
        @keyup.enter="onSearch"
      />
      <el-select v-model="query.resultCode" placeholder="执行结果" clearable style="width: 120px">
        <el-option label="成功 (0)" :value="0" />
        <el-option label="系统异常 (500)" :value="500" />
      </el-select>
      <el-input
        v-model="query.keyword"
        placeholder="动作 / 方法 / 参数关键词"
        clearable
        style="width: 220px"
        @keyup.enter="onSearch"
      />
      <el-button type="primary" @click="onSearch">查询</el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe @row-click="openDetail">
        <el-table-column prop="createTime" label="操作时间" width="152" show-overflow-tooltip />
        <el-table-column prop="username" label="操作人" width="90" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="mono">{{ (row as OperLogRow).username || 'system' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="module" label="业务模块" width="96" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="biz-tag purchase">{{ (row as OperLogRow).module }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="operation" label="操作动作" width="128" show-overflow-tooltip />
        <el-table-column label="结果" width="142">
          <template #default="{ row }">
            <span class="status-pill" :class="(row as OperLogRow).resultCode === 0 ? 'ok' : 'warn'">
              <span class="dot" />
              {{ (row as OperLogRow).resultCode === 0 ? '成功' : `异常 ${(row as OperLogRow).resultCode}` }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="72" align="right">
          <template #default="{ row }">
            <span class="mono">{{ (row as OperLogRow).durationMs ?? 0 }}ms</span>
          </template>
        </el-table-column>
        <el-table-column prop="ip" label="来源 IP" width="112" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="mono">{{ (row as OperLogRow).ip || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="method" label="调用方法" min-width="140" show-overflow-tooltip />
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

    <el-drawer v-model="drawerVisible" title="审计日志详情" size="520px">
      <template v-if="current">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="操作时间">{{ current.createTime }}</el-descriptions-item>
          <el-descriptions-item label="操作账号">{{ current.username || 'system' }}</el-descriptions-item>
          <el-descriptions-item label="业务模块">{{ current.module }}</el-descriptions-item>
          <el-descriptions-item label="操作动作">{{ current.operation }}</el-descriptions-item>
          <el-descriptions-item label="结果码">{{ current.resultCode }}</el-descriptions-item>
          <el-descriptions-item label="耗时">{{ current.durationMs ?? 0 }} ms</el-descriptions-item>
          <el-descriptions-item label="来源 IP" :span="2">{{ current.ip || '—' }}</el-descriptions-item>
          <el-descriptions-item label="方法签名" :span="2">
            <span class="mono">{{ current.method || '—' }}</span>
          </el-descriptions-item>
        </el-descriptions>
        <div class="param-title">脱敏请求参数</div>
        <pre class="param-box mono">{{ formatParams(current.params) }}</pre>
        <template v-if="current.beforeValue">
          <div class="param-title">变更前快照（Before）</div>
          <pre class="param-box mono">{{ formatParams(current.beforeValue) }}</pre>
        </template>
        <template v-if="current.afterValue">
          <div class="param-title">变更后快照（After）</div>
          <pre class="param-box mono">{{ formatParams(current.afterValue) }}</pre>
        </template>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.param-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  margin: 16px 0 8px;
}

.param-box {
  margin: 0;
  padding: 12px;
  border-radius: 6px;
  background: var(--surface-2);
  border: 1px solid var(--border);
  font-size: 12px;
  line-height: 1.5;
  overflow-x: auto;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--text-1);
}
</style>
