<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { fenToYuan, yuanToFen } from '@/utils/money'
import {
  getTrialBalance,
  getVoucherPage,
  listLedgerBooks,
  saveLedgerBook,
  type FinLedgerBookRow,
  type FinVoucherEntryRow,
} from '@/api/book'
import { downloadExportFile } from '@/api/exportCenter'

const userStore = useUserStore()
const activeTab = ref<'books' | 'trial' | 'vouchers'>('books')

const VOUCHER_TYPE_LABELS: Record<string, string> = {
  PURCHASE_ARRIVAL: '申购到账',
  PAYOUT_SETTLED: '返款核销',
  PAYOUT_BOUNCE_REV: '退票冲正',
  FEE_ACCRUAL: '费用计提',
  FEE_SETTLED: '费用划付',
}

const books = ref<FinLedgerBookRow[]>([])
const loadingBooks = ref(false)
const dialogVisible = ref(false)
const saving = ref(false)

const form = reactive({
  id: undefined as string | undefined,
  bookCode: '',
  bookName: '',
  orgCode: '',
  legalEntityName: '',
  unifiedCreditCode: '',
  pbocOrgCode: '',
  fiscalYear: 2026,
  accountingStandard: 'CAS_FUND',
  amlPersonYuan: '500000',
  amlInstYuan: '2000000',
  amlSplitWindowHours: 24,
  amlDormantDays: 90,
  status: 0,
  remark: '',
})

const selectedBook = ref('')
const trialData = ref<any>(null)
const loadingTrial = ref(false)

const vouchers = ref<FinVoucherEntryRow[]>([])
const voucherTotal = ref(0)
const voucherQuery = reactive({
  bookCode: '',
  voucherType: '',
  keyword: '',
  pageNo: 1,
  pageSize: 15,
})

async function loadBooks() {
  loadingBooks.value = true
  try {
    books.value = await listLedgerBooks()
    if (!selectedBook.value && books.value.length) {
      selectedBook.value = books.value[0].bookCode
      voucherQuery.bookCode = books.value[0].bookCode
    }
  } finally {
    loadingBooks.value = false
  }
}

async function loadTrial() {
  loadingTrial.value = true
  try {
    trialData.value = await getTrialBalance({ bookCode: selectedBook.value || undefined })
  } finally {
    loadingTrial.value = false
  }
}

async function loadVouchers() {
  const res = await getVoucherPage({
    bookCode: voucherQuery.bookCode || undefined,
    voucherType: voucherQuery.voucherType || undefined,
    keyword: voucherQuery.keyword || undefined,
    pageNo: voucherQuery.pageNo,
    pageSize: voucherQuery.pageSize,
  })
  vouchers.value = res.list
  voucherTotal.value = Number(res.total)
}

function openCreate() {
  Object.assign(form, {
    id: undefined,
    bookCode: '',
    bookName: '',
    orgCode: '',
    legalEntityName: '',
    unifiedCreditCode: '',
    pbocOrgCode: '',
    fiscalYear: 2026,
    accountingStandard: 'CAS_FUND',
    amlPersonYuan: '500000',
    amlInstYuan: '2000000',
    amlSplitWindowHours: 24,
    amlDormantDays: 90,
    status: 0,
    remark: '',
  })
  dialogVisible.value = true
}

function openEdit(row: FinLedgerBookRow) {
  Object.assign(form, {
    id: row.id,
    bookCode: row.bookCode,
    bookName: row.bookName,
    orgCode: row.orgCode,
    legalEntityName: row.legalEntityName,
    unifiedCreditCode: row.unifiedCreditCode || '',
    pbocOrgCode: row.pbocOrgCode || '',
    fiscalYear: row.fiscalYear || 2026,
    accountingStandard: row.accountingStandard || 'CAS_FUND',
    amlPersonYuan: fenToYuan(row.amlLargePersonFen ?? 50000000).replace(/,/g, ''),
    amlInstYuan: fenToYuan(row.amlLargeInstFen ?? 200000000).replace(/,/g, ''),
    amlSplitWindowHours: row.amlSplitWindowHours || 24,
    amlDormantDays: row.amlDormantDays || 90,
    status: row.status ?? 0,
    remark: row.remark || '',
  })
  dialogVisible.value = true
}

async function onSave() {
  if (!form.bookCode.trim() || !form.bookName.trim() || !form.orgCode.trim()) {
    ElMessage.warning('请填写账套编码、名称和机构编码')
    return
  }
  saving.value = true
  try {
    await saveLedgerBook({
      id: form.id,
      bookCode: form.bookCode.trim().toUpperCase(),
      bookName: form.bookName.trim(),
      orgCode: form.orgCode.trim().toUpperCase(),
      legalEntityName: form.legalEntityName.trim() || form.bookName.trim(),
      unifiedCreditCode: form.unifiedCreditCode.trim() || undefined,
      pbocOrgCode: form.pbocOrgCode.trim() || undefined,
      fiscalYear: form.fiscalYear,
      accountingStandard: form.accountingStandard,
      amlLargePersonFen: yuanToFen(form.amlPersonYuan || '500000'),
      amlLargeInstFen: yuanToFen(form.amlInstYuan || '2000000'),
      amlSplitWindowHours: form.amlSplitWindowHours,
      amlDormantDays: form.amlDormantDays,
      status: form.status,
      remark: form.remark || undefined,
    })
    ElMessage.success('法人账套已保存')
    dialogVisible.value = false
    await loadBooks()
  } finally {
    saving.value = false
  }
}

async function onExportVouchers() {
  const res = await downloadExportFile('/export/fin-vouchers', {
    bookCode: voucherQuery.bookCode || undefined,
    voucherType: voucherQuery.voucherType || undefined,
  })
  ElMessage.success(`导出完成：${res.fileName}（${res.rowCount} 行 · SHA-256 ${res.sha256.slice(0, 12)}...）`)
}

onMounted(async () => {
  await loadBooks()
  await Promise.all([loadTrial(), loadVouchers()])
})
</script>

<template>
  <div class="books-page">
    <div class="card head-bar">
      <div>
        <div class="head-title">多法人独立财务账套与总账隔离</div>
        <div class="head-sub">独立法人核算主体配置、跨账套权限隔离、自动复式记账凭证及实时试算平衡</div>
      </div>
      <div>
        <el-button v-if="userStore.hasPerm('system:book:manage')" type="primary" @click="openCreate">新增法人账套</el-button>
      </div>
    </div>

    <div class="card" style="padding: 14px 16px">
      <el-tabs v-model="activeTab" @tab-change="(name) => { if (name === 'trial') loadTrial(); if (name === 'vouchers') loadVouchers() }">
        <el-tab-pane label="法人账套主数据" name="books">
          <el-table :data="books" :loading="loadingBooks" stripe>
            <el-table-column prop="bookCode" label="账套编码" width="104" />
            <el-table-column prop="bookName" label="账套名称" width="136" show-overflow-tooltip />
            <el-table-column prop="orgCode" label="机构" width="84" />
            <el-table-column prop="legalEntityName" label="法人主体全称" min-width="150" show-overflow-tooltip />
            <el-table-column prop="pbocOrgCode" label="人行报送码" width="128" show-overflow-tooltip />
            <el-table-column label="自然人AML门槛" width="114" align="right">
              <template #default="{ row }">{{ fenToYuan(row.amlLargePersonFen) }} 元</template>
            </el-table-column>
            <el-table-column label="机构AML门槛" width="114" align="right">
              <template #default="{ row }">{{ fenToYuan(row.amlLargeInstFen) }} 元</template>
            </el-table-column>
            <el-table-column label="状态" width="68" align="center">
              <template #default="{ row }">
                <el-tag :type="row.status === 0 ? 'success' : 'info'" size="small">{{ row.status === 0 ? '启用' : '封存' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="76" fixed="right" align="center">
              <template #default="{ row }">
                <el-button v-if="userStore.hasPerm('system:book:manage')" link type="primary" @click="openEdit(row as FinLedgerBookRow)">配置</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="分账套科目试算平衡" name="trial">
          <div style="display: flex; gap: 10px; align-items: center; margin-bottom: 12px">
            <el-select v-model="selectedBook" style="width: 220px" @change="loadTrial">
              <el-option v-for="b in books" :key="b.bookCode" :label="`${b.bookCode} · ${b.bookName}`" :value="b.bookCode" />
            </el-select>
            <el-button :loading="loadingTrial" @click="loadTrial">刷新试算</el-button>
            <el-tag v-if="trialData" :type="trialData.balanced ? 'success' : 'danger'">
              {{ trialData.balanced ? '借贷平衡校验通过' : '借贷不平衡' }}
            </el-tag>
            <span v-if="trialData" class="mono" style="font-size: 13px; color: var(--text-2)">
              借方合计 {{ fenToYuan(trialData.totalDebitFen) }} 元 / 贷方合计 {{ fenToYuan(trialData.totalCreditFen) }} 元（{{ trialData.entryCount }} 条分录）
            </span>
          </div>
          <el-table :data="trialData?.subjects || []" stripe>
            <el-table-column prop="subjectCode" label="科目编码" width="120" />
            <el-table-column prop="subjectName" label="会计科目名称" min-width="200" />
            <el-table-column label="借方发生额(元)" width="160" align="right">
              <template #default="{ row }">{{ fenToYuan(row.debitTotal) }}</template>
            </el-table-column>
            <el-table-column label="贷方发生额(元)" width="160" align="right">
              <template #default="{ row }">{{ fenToYuan(row.creditTotal) }}</template>
            </el-table-column>
            <el-table-column label="净轧差(元)" width="160" align="right">
              <template #default="{ row }">{{ fenToYuan(row.netFen) }}</template>
            </el-table-column>
            <el-table-column prop="entryCount" label="分录数" width="90" align="center" />
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="复式财务凭证分录" name="vouchers">
          <div style="display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px">
            <el-select v-model="voucherQuery.bookCode" placeholder="全部权限账套" clearable style="width: 200px" @change="loadVouchers">
              <el-option v-for="b in books" :key="b.bookCode" :label="`${b.bookCode} · ${b.bookName}`" :value="b.bookCode" />
            </el-select>
            <el-select v-model="voucherQuery.voucherType" placeholder="凭证类型" clearable style="width: 170px" @change="loadVouchers">
              <el-option label="申购到账 PURCHASE_ARRIVAL" value="PURCHASE_ARRIVAL" />
              <el-option label="返款核销 PAYOUT_SETTLED" value="PAYOUT_SETTLED" />
              <el-option label="退票冲正 PAYOUT_BOUNCE_REV" value="PAYOUT_BOUNCE_REV" />
              <el-option label="费用计提 FEE_ACCRUAL" value="FEE_ACCRUAL" />
              <el-option label="费用划付 FEE_SETTLED" value="FEE_SETTLED" />
            </el-select>
            <el-input v-model="voucherQuery.keyword" placeholder="凭证号 / 来源单号" clearable style="width: 180px" @keyup.enter="loadVouchers" />
            <el-button type="primary" @click="loadVouchers">查询</el-button>
            <el-button @click="onExportVouchers">导出分录 CSV</el-button>
          </div>
          <el-table :data="vouchers" stripe>
            <el-table-column prop="bookCode" label="账套" width="90" show-overflow-tooltip />
            <el-table-column prop="voucherNo" label="凭证号" width="142" show-overflow-tooltip />
            <el-table-column prop="bizDate" label="业务日" width="96" />
            <el-table-column prop="voucherType" label="类型" width="84">
              <template #default="{ row }">{{ VOUCHER_TYPE_LABELS[row.voucherType] || row.voucherType }}</template>
            </el-table-column>
            <el-table-column prop="subjectCode" label="科目" width="68" />
            <el-table-column prop="subjectName" label="科目名称" min-width="115" show-overflow-tooltip />
            <el-table-column label="方向" width="54" align="center">
              <template #default="{ row }">
                <el-tag :type="row.dcFlag === 'D' ? 'primary' : 'warning'" size="small">{{ row.dcFlag === 'D' ? '借' : '贷' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="金额(元)" width="106" align="right">
              <template #default="{ row }">{{ fenToYuan(row.amount) }}</template>
            </el-table-column>
            <el-table-column prop="sourceBizNo" label="来源单号" width="138" show-overflow-tooltip />
            <el-table-column prop="summary" label="摘要" min-width="130" show-overflow-tooltip />
          </el-table>
          <el-pagination
            v-model:current-page="voucherQuery.pageNo"
            v-model:page-size="voucherQuery.pageSize"
            :total="voucherTotal"
            layout="total, prev, pager, next"
            style="margin-top: 12px; justify-content: flex-end"
            @change="loadVouchers"
          />
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑法人账套参数' : '新增独立法人账套'" width="560px">
      <el-form label-width="135px">
        <el-form-item label="账套编码" required>
          <el-input v-model="form.bookCode" :disabled="Boolean(form.id)" placeholder="如 BOOK-SH" />
        </el-form-item>
        <el-form-item label="账套名称" required>
          <el-input v-model="form.bookName" placeholder="如 汇盈通上海资管账套" />
        </el-form-item>
        <el-form-item label="绑定机构编码" required>
          <el-input v-model="form.orgCode" placeholder="如 SH_CORP" />
        </el-form-item>
        <el-form-item label="法人主体全称" required>
          <el-input v-model="form.legalEntityName" />
        </el-form-item>
        <el-form-item label="人行报告机构码">
          <el-input v-model="form.pbocOrgCode" placeholder="如 F3100000000002" />
        </el-form-item>
        <el-form-item label="统一社会信用代码">
          <el-input v-model="form.unifiedCreditCode" />
        </el-form-item>
        <el-form-item label="自然人大额门槛(元)">
          <el-input v-model="form.amlPersonYuan" />
        </el-form-item>
        <el-form-item label="机构大额门槛(元)">
          <el-input v-model="form.amlInstYuan" />
        </el-form-item>
        <el-form-item label="拆单扫描窗口(h)">
          <el-input-number v-model="form.amlSplitWindowHours" :min="1" :max="168" />
        </el-form-item>
        <el-form-item label="睡眠户静默天数">
          <el-input-number v-model="form.amlDormantDays" :min="7" :max="365" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="0">启用</el-radio>
            <el-radio :value="1">封存</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSave">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.books-page { display: flex; flex-direction: column; gap: 14px; }
.head-bar { padding: 14px 18px; display: flex; justify-content: space-between; align-items: center; }
.head-title { font-size: 16px; font-weight: 700; color: var(--text-1); }
.head-sub { font-size: 12px; color: var(--text-2); margin-top: 4px; }
</style>
