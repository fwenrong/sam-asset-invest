<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { fenToYuan } from '@/utils/money'
import { localToday } from '@/utils/date'
import { listLedgerBooks, type FinLedgerBookRow } from '@/api/book'
import { getAmlReportDetail, getAmlReportPage, screenDailyAml, submitAmlReceipt, type AmlReportRow } from '@/api/aml'
import { downloadExportFile } from '@/api/exportCenter'

const userStore = useUserStore()
const books = ref<FinLedgerBookRow[]>([])
const rows = ref<AmlReportRow[]>([])
const total = ref(0)
const loading = ref(false)
const screening = ref(false)

const query = reactive({
  bookCode: '',
  reportType: '',
  status: '',
  reportDate: localToday(),
  pageNo: 1,
  pageSize: 15,
})

const xmlDialogVisible = ref(false)
const activeXml = ref('')
const activeTitle = ref('')

async function loadBooks() {
  books.value = await listLedgerBooks()
}

async function load() {
  loading.value = true
  try {
    const res = await getAmlReportPage({
      bookCode: query.bookCode || undefined,
      reportType: query.reportType || undefined,
      status: query.status || undefined,
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    })
    rows.value = res.list
    total.value = Number(res.total)
  } finally {
    loading.value = false
  }
}

async function onScreen() {
  screening.value = true
  try {
    const res = await screenDailyAml({
      reportDate: query.reportDate || undefined,
      bookCode: query.bookCode || undefined,
    })
    ElMessage.success(`反洗钱筛查完成：大额(LVTR) +${res.largeValueCreated}，可疑(STR) +${res.suspiciousCreated}`)
    await load()
  } finally {
    screening.value = false
  }
}

async function onViewXml(row: AmlReportRow) {
  const detail = await getAmlReportDetail(row.id)
  activeTitle.value = `${detail.reportNo} · 人行标准 XML 报送报文`
  activeXml.value = detail.xmlContent || ''
  xmlDialogVisible.value = true
}

async function onExportSingleXml(row: AmlReportRow) {
  const res = await downloadExportFile(`/aml/reports/${row.id}/export-xml`)
  ElMessage.success(`XML 已导出：${res.fileName}（SHA-256 ${res.sha256.slice(0, 12)}...）`)
  await load()
}

async function onExportBatchXml() {
  const res = await downloadExportFile('/export/aml-xml', {
    bookCode: query.bookCode || undefined,
    reportDate: query.reportDate || undefined,
    reportType: query.reportType || undefined,
  })
  ElMessage.success(`批量报送包已导出：${res.fileName}（${res.rowCount} 条 · SHA-256 ${res.sha256.slice(0, 12)}...）`)
  await load()
}

async function onExportCsv() {
  const res = await downloadExportFile('/export/aml-ledger', {
    bookCode: query.bookCode || undefined,
    reportType: query.reportType || undefined,
  })
  ElMessage.success(`台账已导出：${res.fileName}（${res.rowCount} 行）`)
}

async function onSubmitReceipt(row: AmlReportRow) {
  const { value } = await ElMessageBox.prompt('请输入人行反洗钱系统受理回执编号', `登记报送回执 · ${row.reportNo}`, {
    inputPlaceholder: '如 PBOC-ACK-20261217-001',
  })
  if (!value || !value.trim()) return
  await submitAmlReceipt(row.id, value.trim())
  ElMessage.success('已登记人行回执并确认 SUBMITTED')
  await load()
}

onMounted(async () => {
  await loadBooks()
  await load()
})
</script>

<template>
  <div class="aml-page">
    <div class="card head-bar">
      <div>
        <div class="head-title">反洗钱大额(LVTR)与可疑交易(STR)监管报送</div>
        <div class="head-sub">按独立法人账套执行人行 0502/0503 大额及可疑特征筛查、生成 PBOC-JR-0053 XML 报送包与审计存证</div>
      </div>
      <div style="display: flex; gap: 8px; flex-wrap: wrap">
        <el-date-picker v-model="query.reportDate" type="date" value-format="YYYY-MM-DD" style="width: 140px" />
        <el-button v-if="userStore.hasPerm('compliance:aml:manage')" type="primary" :loading="screening" @click="onScreen">
          执行日度 AML 筛查
        </el-button>
        <el-button v-if="userStore.hasPerm('compliance:aml:manage')" type="warning" @click="onExportBatchXml">
          导出批量 XML 报送包
        </el-button>
        <el-button @click="onExportCsv">导出 CSV 台账</el-button>
      </div>
    </div>

    <div class="card" style="padding: 14px 16px">
      <div style="display: flex; gap: 8px; margin-bottom: 12px; flex-wrap: wrap">
        <el-select v-model="query.bookCode" placeholder="全部账套" clearable style="width: 190px" @change="load">
          <el-option v-for="b in books" :key="b.bookCode" :label="`${b.bookCode} · ${b.bookName}`" :value="b.bookCode" />
        </el-select>
        <el-select v-model="query.reportType" placeholder="报告类型" clearable style="width: 150px" @change="load">
          <el-option label="大额交易 LVTR" value="LARGE_VALUE" />
          <el-option label="可疑交易 STR" value="SUSPICIOUS" />
        </el-select>
        <el-select v-model="query.status" placeholder="报送状态" clearable style="width: 140px" @change="load">
          <el-option label="草稿 DRAFT" value="DRAFT" />
          <el-option label="已导出 EXPORTED" value="EXPORTED" />
          <el-option label="已报送 SUBMITTED" value="SUBMITTED" />
        </el-select>
        <el-button @click="load">查询</el-button>
      </div>

      <el-table :data="rows" :loading="loading" stripe>
        <el-table-column prop="reportNo" label="报送编号" width="128" show-overflow-tooltip />
        <el-table-column prop="bookCode" label="账套" width="82" show-overflow-tooltip />
        <el-table-column label="类型" width="86" align="center">
          <template #default="{ row }">
            <el-tag :type="row.reportType === 'SUSPICIOUS' ? 'danger' : 'warning'" size="small">
              {{ row.reportType === 'LARGE_VALUE' ? '大额 LVTR' : '可疑 STR' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="featureCode" label="特征码" width="84" show-overflow-tooltip />
        <el-table-column prop="reportDate" label="业务日" width="94" />
        <el-table-column prop="customerName" label="客户名称" width="84" show-overflow-tooltip />
        <el-table-column label="金额(元)" width="96" align="right">
          <template #default="{ row }">{{ fenToYuan(row.totalAmountFen) }}</template>
        </el-table-column>
        <el-table-column prop="riskScore" label="风险分" width="66" align="center" />
        <el-table-column prop="status" label="状态" width="82" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 'SUBMITTED' ? 'success' : row.status === 'EXPORTED' ? 'primary' : 'info'" size="small">
              {{ ({ DRAFT: '草稿', EXPORTED: '已导出', SUBMITTED: '已报送' } as Record<string, string>)[row.status] || row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="筛查依据 / 回执" min-width="110" show-overflow-tooltip>
          <template #default="{ row }">
            {{ row.pbocReceiptNo ? `[回执 ${row.pbocReceiptNo}] ` : '' }}{{ row.reason }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="152" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="onViewXml(row as AmlReportRow)">报文</el-button>
            <el-button v-if="userStore.hasPerm('compliance:aml:manage')" link type="primary" @click="onExportSingleXml(row as AmlReportRow)">
              下载XML
            </el-button>
            <el-button
              v-if="row.status !== 'SUBMITTED' && userStore.hasPerm('compliance:aml:manage')"
              link
              type="success"
              @click="onSubmitReceipt(row as AmlReportRow)"
            >
              登记回执
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next"
        style="margin-top: 12px; justify-content: flex-end"
        @change="load"
      />
    </div>

    <el-dialog v-model="xmlDialogVisible" :title="activeTitle" width="720px">
      <pre class="xml-preview">{{ activeXml }}</pre>
    </el-dialog>
  </div>
</template>

<style scoped>
.aml-page { display: flex; flex-direction: column; gap: 14px; }
.head-bar { padding: 14px 18px; display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.head-title { font-size: 16px; font-weight: 700; color: var(--text-1); }
.head-sub { font-size: 12px; color: var(--text-2); margin-top: 4px; }
.xml-preview {
  background: #0f172a;
  color: #e2e8f0;
  padding: 14px;
  border-radius: 6px;
  font-size: 12px;
  line-height: 1.5;
  max-height: 460px;
  overflow: auto;
  white-space: pre-wrap;
}
</style>
