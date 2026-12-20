<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { downloadExportFile, getExportHistory, type ExportRecordRow } from '@/api/exportCenter'
import { localToday } from '@/utils/date'

const userStore = useUserStore()
const EXPORT_TYPE_LABELS: Record<string, string> = {
  RECONCILE_STATEMENT: '银行对账单',
  TRADE_VOUCHER: '交易电子交割凭证',
  TRADE_ORDER_LEDGER: '交易订单台账',
  HOLDING_STATEMENT: '持仓对账单',
  RISK_EVIDENCE: '风控证据台账',
  AML_PACKET_XML: 'AML 批量XML报文',
  AML_LVTR_XML: 'AML 大额XML报文',
  AML_STR_XML: 'AML 可疑XML报文',
  AML_REPORT_CSV: 'AML 报送台账',
  FIN_VOUCHER_CSV: '账套财务凭证',
}
const working = ref(false)
const history = ref<ExportRecordRow[]>([])
const total = ref(0)
const query = reactive({ exportType: '', pageNo: 1, pageSize: 10 })

const forms = reactive({
  statementDate: localToday(),
  matchStatus: '',
  orderStatus: '',
  voucherOrderId: '',
  holdingCustomerId: '',
  snapshotDate: '',
  evidenceDecision: '',
  amlBookCode: '',
  amlReportDate: localToday(),
  finBookCode: '',
})

async function loadHistory() {
  const res = await getExportHistory({
    exportType: query.exportType || undefined,
    pageNo: query.pageNo,
    pageSize: query.pageSize,
  })
  history.value = res.list
  total.value = Number(res.total)
}

async function runExport(endpoint: string, params?: Record<string, any>) {
  working.value = true
  try {
    const res = await downloadExportFile(endpoint, params)
    ElMessage.success(`导出完成：${res.fileName}（${res.rowCount} 行 · SHA-256 ${res.sha256.slice(0, 12)}...）`)
    await loadHistory()
  } finally {
    working.value = false
  }
}

async function onExportVoucher() {
  if (!forms.voucherOrderId.trim()) {
    ElMessage.warning('请输入需要生成交割凭证的订单 ID')
    return
  }
  await runExport(`/export/trade-voucher/${forms.voucherOrderId.trim()}`)
}

onMounted(loadHistory)
</script>

<template>
  <div class="export-page">
    <div class="export-grid">
      <div class="card exp-card">
        <div class="exp-title">银行三方对账单导出 (CSV)</div>
        <div class="exp-desc">导出指定对账日的银行与系统清算勾兑明细及未达账差异。</div>
        <div class="exp-controls">
          <el-date-picker v-model="forms.statementDate" type="date" value-format="YYYY-MM-DD" style="width: 145px" />
          <el-select v-model="forms.matchStatus" placeholder="全部状态" clearable style="width: 135px">
            <el-option label="已匹配 MATCHED" value="MATCHED" />
            <el-option label="仅银行 BANK_ONLY" value="BANK_ONLY" />
            <el-option label="仅系统 SYS_ONLY" value="SYS_ONLY" />
            <el-option label="金额不符" value="AMOUNT_MISMATCH" />
          </el-select>
          <el-button v-if="userStore.hasPerm('export:center:run')" type="primary" :loading="working" @click="runExport('/export/reconcile-statement', { statementDate: forms.statementDate, matchStatus: forms.matchStatus || undefined })">
            导出对账单
          </el-button>
        </div>
      </div>

      <div class="card exp-card">
        <div class="exp-title">单笔交易电子交割凭证 (HTML)</div>
        <div class="exp-desc">生成可打印电子交割回单，附带下单风控证据快照与 SHA-256 存证校验。</div>
        <div class="exp-controls">
          <el-input v-model="forms.voucherOrderId" placeholder="输入订单 ID" style="width: 160px" />
          <el-button v-if="userStore.hasPerm('export:center:run')" type="primary" :loading="working" @click="onExportVoucher">
            导出交割凭证
          </el-button>
        </div>
      </div>

      <div class="card exp-card">
        <div class="exp-title">交易订单与确认台账 (CSV)</div>
        <div class="exp-desc">按数据权限导出机构范围交易申赎流水、净值与手续费台账。</div>
        <div class="exp-controls">
          <el-select v-model="forms.orderStatus" placeholder="全部状态" clearable style="width: 145px">
            <el-option label="SUBMIT 待缴款" value="SUBMIT" />
            <el-option label="PAID 已缴款" value="PAID" />
            <el-option label="REGISTERED 已登记" value="REGISTERED" />
            <el-option label="COMPLETED 已完成" value="COMPLETED" />
          </el-select>
          <el-button v-if="userStore.hasPerm('export:center:run')" type="primary" :loading="working" @click="runExport('/export/trade-orders', { status: forms.orderStatus || undefined })">
            导出交易台账
          </el-button>
        </div>
      </div>

      <div class="card exp-card">
        <div class="exp-title">客户持仓与快照对账单 (CSV)</div>
        <div class="exp-desc">支持导出实时持仓或指定日终快照日的客户份额与浮动盈亏对账单。</div>
        <div class="exp-controls">
          <el-input v-model="forms.holdingCustomerId" placeholder="客户 ID (可选)" style="width: 120px" />
          <el-date-picker v-model="forms.snapshotDate" type="date" value-format="YYYY-MM-DD" placeholder="快照日(空=实时)" style="width: 150px" />
          <el-button v-if="userStore.hasPerm('export:center:run')" type="primary" :loading="working" @click="runExport('/export/holding-statement', { customerId: forms.holdingCustomerId || undefined, snapshotDate: forms.snapshotDate || undefined })">
            导出持仓对账单
          </el-button>
        </div>
      </div>

      <div class="card exp-card">
        <div class="exp-title">风控决策不可篡改证据 (CSV)</div>
        <div class="exp-desc">导出适当性匹配、黑名单拦截与全局规则裁决的完整合规审计日志。</div>
        <div class="exp-controls">
          <el-select v-model="forms.evidenceDecision" placeholder="全部裁决" clearable style="width: 145px">
            <el-option label="BLOCK 拦截" value="BLOCK" />
            <el-option label="WARN 警告" value="WARN" />
            <el-option label="PASS 通过" value="PASS" />
          </el-select>
          <el-button v-if="userStore.hasPerm('export:center:run')" type="primary" :loading="working" @click="runExport('/export/risk-evidence', { decision: forms.evidenceDecision || undefined })">
            导出风控证据
          </el-button>
        </div>
      </div>

      <div class="card exp-card">
        <div class="exp-title">反洗钱人行标准 XML 报文包</div>
        <div class="exp-desc">导出 PBOC-JR-0053 标准大额(LVTR)/可疑(STR) XML 报送包并登记审计留痕。</div>
        <div class="exp-controls">
          <el-input v-model="forms.amlBookCode" placeholder="账套(空=权限内)" style="width: 135px" />
          <el-date-picker v-model="forms.amlReportDate" type="date" value-format="YYYY-MM-DD" style="width: 140px" />
          <el-button v-if="userStore.hasPerm('compliance:aml:manage')" type="warning" :loading="working" @click="runExport('/export/aml-xml', { bookCode: forms.amlBookCode || undefined, reportDate: forms.amlReportDate || undefined })">
            导出 AML XML
          </el-button>
        </div>
      </div>

      <div class="card exp-card">
        <div class="exp-title">多法人账套复式凭证分录 (CSV)</div>
        <div class="exp-desc">按独立账套隔离导出申购到账、返款核销、退票冲正与费用计提凭证分录。</div>
        <div class="exp-controls">
          <el-input v-model="forms.finBookCode" placeholder="账套编码(如 BOOK-HQ)" style="width: 165px" />
          <el-button v-if="userStore.hasPerm('system:book:query')" type="primary" :loading="working" @click="runExport('/export/fin-vouchers', { bookCode: forms.finBookCode || undefined })">
            导出账套凭证
          </el-button>
        </div>
      </div>
    </div>

    <div class="card" style="padding: 14px 16px">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px">
        <span style="font-weight: 700">导出审计台账（防篡改 SHA-256 留痕）</span>
        <div style="display: flex; gap: 8px">
          <el-select v-model="query.exportType" placeholder="全部类型" clearable style="width: 180px" @change="loadHistory">
            <el-option label="银行对账单" value="RECONCILE_STATEMENT" />
            <el-option label="交易电子交割凭证" value="TRADE_VOUCHER" />
            <el-option label="交易订单台账" value="TRADE_ORDER_LEDGER" />
            <el-option label="持仓对账单" value="HOLDING_STATEMENT" />
            <el-option label="风控证据台账" value="RISK_EVIDENCE" />
            <el-option label="AML 批量XML报文" value="AML_PACKET_XML" />
            <el-option label="AML 大额XML报文" value="AML_LVTR_XML" />
            <el-option label="AML 可疑XML报文" value="AML_STR_XML" />
            <el-option label="AML 报送台账" value="AML_REPORT_CSV" />
            <el-option label="账套财务凭证" value="FIN_VOUCHER_CSV" />
          </el-select>
          <el-button @click="loadHistory">刷新</el-button>
        </div>
      </div>
      <el-table :data="history" stripe>
        <el-table-column prop="exportNo" label="导出批次号" width="136" show-overflow-tooltip />
        <el-table-column prop="exportType" label="类型" width="120" show-overflow-tooltip>
          <template #default="{ row }">
            {{ EXPORT_TYPE_LABELS[(row as ExportRecordRow).exportType] || (row as ExportRecordRow).exportType }}
          </template>
        </el-table-column>
        <el-table-column prop="fileName" label="文件名" min-width="150" show-overflow-tooltip />
        <el-table-column prop="format" label="格式" width="64" align="center" />
        <el-table-column prop="rowCount" label="行数" width="64" align="center" />
        <el-table-column prop="fileSha256" label="SHA-256 校验码" min-width="160" show-overflow-tooltip />
        <el-table-column prop="operator" label="操作人" width="84" show-overflow-tooltip />
        <el-table-column prop="createTime" label="导出时间" width="150" />
      </el-table>
      <el-pagination
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next"
        style="margin-top: 12px; justify-content: flex-end"
        @change="loadHistory"
      />
    </div>
  </div>
</template>

<style scoped>
.export-page { display: flex; flex-direction: column; gap: 14px; }
.export-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(340px, 1fr)); gap: 12px; }
.exp-card { padding: 14px 16px; display: flex; flex-direction: column; gap: 8px; }
.exp-title { font-size: 14px; font-weight: 700; color: var(--text-1); }
.exp-desc { font-size: 12px; color: var(--text-2); min-height: 32px; }
.exp-controls { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
</style>
