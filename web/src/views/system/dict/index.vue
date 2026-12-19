<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  createDictType,
  deleteDictData,
  deleteDictType,
  getDictDataList,
  getDictTypePage,
  saveDictData,
  updateDictType,
  type DictDataRow,
  type DictTypeRow,
} from '@/api/system'

const userStore = useUserStore()
const canSave = () => userStore.hasPerm('system:dict:save')

/* ---------- 左栏：字典类型 ---------- */
const typeLoading = ref(false)
const typeRows = ref<DictTypeRow[]>([])
const typeTotal = ref(0)
const typeQuery = reactive({ pageNo: 1, pageSize: 10, keyword: '' })
const selectedType = ref<DictTypeRow | null>(null)

const typeDialogVisible = ref(false)
const typeDialogTitle = ref('新增字典类型')
const typeSaving = ref(false)
const typeForm = reactive({ id: undefined as string | undefined, name: '', code: '', remark: '' })

async function loadTypes() {
  typeLoading.value = true
  try {
    const data = await getDictTypePage({ ...typeQuery })
    typeRows.value = data.list
    typeTotal.value = Number(data.total)
    // 选中项被过滤/删除时回退到第一行
    if (selectedType.value && !data.list.some((t) => t.id === selectedType.value!.id)) {
      selectedType.value = null
    }
    if (!selectedType.value && data.list.length > 0) {
      selectType(data.list[0])
    }
    if (data.list.length === 0) {
      selectedType.value = null
      dataRows.value = []
    }
  } finally {
    typeLoading.value = false
  }
}

function selectType(row: DictTypeRow) {
  selectedType.value = row
  loadData()
}

function openTypeCreate() {
  typeDialogTitle.value = '新增字典类型'
  Object.assign(typeForm, { id: undefined, name: '', code: '', remark: '' })
  typeDialogVisible.value = true
}

function openTypeEdit(row: DictTypeRow) {
  typeDialogTitle.value = '编辑字典类型'
  Object.assign(typeForm, { id: row.id, name: row.name, code: row.code, remark: row.remark || '' })
  typeDialogVisible.value = true
}

async function saveType() {
  if (!typeForm.name.trim() || !typeForm.code.trim()) {
    ElMessage.warning('请填写字典名称与编码')
    return
  }
  typeSaving.value = true
  try {
    if (typeForm.id) {
      await updateDictType({ id: typeForm.id, name: typeForm.name.trim(), code: typeForm.code.trim(), remark: typeForm.remark || undefined })
    } else {
      await createDictType({ name: typeForm.name.trim(), code: typeForm.code.trim(), remark: typeForm.remark || undefined })
    }
    ElMessage.success('已保存')
    typeDialogVisible.value = false
    await loadTypes()
  } finally {
    typeSaving.value = false
  }
}

async function onDeleteType(row: DictTypeRow) {
  await ElMessageBox.confirm(
    `确认删除字典「${row.name}（${row.code}）」？其下存在字典项时将拒绝删除。`,
    '删除字典类型',
    { type: 'warning' },
  )
  await deleteDictType(row.id)
  ElMessage.success('字典类型已删除')
  await loadTypes()
}

/* ---------- 右栏：字典项 ---------- */
const dataLoading = ref(false)
const dataRows = ref<DictDataRow[]>([])

const dataDialogVisible = ref(false)
const dataDialogTitle = ref('新增字典项')
const dataSaving = ref(false)
const dataForm = reactive({
  id: undefined as string | undefined,
  label: '',
  value: '',
  sort: 0 as number,
  remark: '',
})

async function loadData() {
  if (!selectedType.value) return
  dataLoading.value = true
  try {
    dataRows.value = await getDictDataList(selectedType.value.id)
  } finally {
    dataLoading.value = false
  }
}

function openDataCreate() {
  dataDialogTitle.value = '新增字典项'
  Object.assign(dataForm, { id: undefined, label: '', value: '', sort: (dataRows.value.length + 1) * 10, remark: '' })
  dataDialogVisible.value = true
}

function openDataEdit(row: DictDataRow) {
  dataDialogTitle.value = '编辑字典项'
  Object.assign(dataForm, { id: row.id, label: row.label, value: row.value, sort: row.sort, remark: row.remark || '' })
  dataDialogVisible.value = true
}

async function saveData() {
  if (!selectedType.value) return
  if (!dataForm.label.trim() || !dataForm.value.trim()) {
    ElMessage.warning('请填写显示名称与存储值')
    return
  }
  dataSaving.value = true
  try {
    await saveDictData({
      id: dataForm.id,
      dictTypeId: selectedType.value.id,
      label: dataForm.label.trim(),
      value: dataForm.value.trim(),
      sort: dataForm.sort,
      remark: dataForm.remark || undefined,
    })
    ElMessage.success('已保存')
    dataDialogVisible.value = false
    await loadData()
  } finally {
    dataSaving.value = false
  }
}

async function onDeleteData(row: DictDataRow) {
  await ElMessageBox.confirm(`确认删除字典项「${row.label}」？`, '删除字典项', { type: 'warning' })
  await deleteDictData(row.id)
  ElMessage.success('字典项已删除')
  await loadData()
}

onMounted(loadTypes)
</script>

<template>
  <div class="page">
    <div class="dict-layout">
      <!-- 左：字典类型 -->
      <div class="card type-pane">
        <div class="pane-toolbar">
          <el-input
            v-model="typeQuery.keyword"
            placeholder="名称 / 编码"
            clearable
            style="width: 150px"
            @keyup.enter="loadTypes"
          />
          <el-button type="primary" @click="loadTypes">查询</el-button>
          <el-button v-if="canSave()" type="primary" plain @click="openTypeCreate">新增</el-button>
        </div>
        <el-table
          v-loading="typeLoading"
          :data="typeRows"
          size="small"
          highlight-current-row
          :row-class-name="({ row }: { row: DictTypeRow }) => (selectedType?.id === row.id ? 'current-type' : '')"
          @row-click="selectType"
        >
          <el-table-column prop="name" label="字典" min-width="100" show-overflow-tooltip />
          <el-table-column prop="code" label="编码" min-width="120" show-overflow-tooltip />
          <el-table-column label="操作" width="70">
            <template #default="{ row }">
              <el-button v-if="canSave()" link type="primary" size="small" @click.stop="openTypeEdit(row as DictTypeRow)">
                编辑
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination
          v-model:current-page="typeQuery.pageNo"
          v-model:page-size="typeQuery.pageSize"
          :total="typeTotal"
          layout="total, prev, pager, next"
          small
          style="margin-top: 10px; justify-content: flex-end"
          @change="loadTypes"
        />
        <div v-if="selectedType" class="type-meta">
          <span class="type-name">{{ selectedType.name }}</span>
          <el-tag v-if="selectedType.status === 1" type="danger" size="small">已停用</el-tag>
          <el-button
            v-if="canSave()"
            link
            type="danger"
            size="small"
            style="margin-left: auto"
            @click="onDeleteType(selectedType)"
          >
            删除类型
          </el-button>
        </div>
        <div v-if="selectedType?.remark" class="type-remark">{{ selectedType.remark }}</div>
      </div>

      <!-- 右：字典项 -->
      <div class="card data-pane">
        <div class="pane-toolbar">
          <span class="pane-title">
            {{ selectedType ? `字典项 · ${selectedType.name}（${selectedType.code}）` : '请选择左侧字典类型' }}
          </span>
          <el-button
            v-if="selectedType && canSave()"
            type="primary"
            plain
            @click="openDataCreate"
          >
            新增字典项
          </el-button>
        </div>
        <el-table v-loading="dataLoading" :data="dataRows" stripe>
          <el-table-column prop="label" label="显示名称" min-width="120" show-overflow-tooltip />
          <el-table-column prop="value" label="存储值" min-width="96" show-overflow-tooltip>
            <template #default="{ row }">
              <code class="value-code">{{ (row as DictDataRow).value }}</code>
            </template>
          </el-table-column>
          <el-table-column prop="sort" label="排序" width="60" align="center" />
          <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
          <el-table-column label="状态" width="72" align="center">
            <template #default="{ row }">
              <el-tag :type="(row as DictDataRow).status === 0 ? 'success' : 'danger'" size="small">
                {{ (row as DictDataRow).status === 0 ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" width="152" show-overflow-tooltip />
          <el-table-column v-if="canSave()" label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDataEdit(row as DictDataRow)">编辑</el-button>
              <el-button link type="danger" @click="onDeleteData(row as DictDataRow)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- 新增 / 编辑字典类型 -->
    <el-dialog v-model="typeDialogVisible" :title="typeDialogTitle" width="460px">
      <el-form :model="typeForm" label-width="90px">
        <el-form-item label="字典名称" required>
          <el-input v-model="typeForm.name" maxlength="50" placeholder="如：客户类型" />
        </el-form-item>
        <el-form-item label="字典编码" required>
          <el-input v-model="typeForm.code" maxlength="50" placeholder="小写字母/数字/下划线，如 customer_type" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="typeForm.remark" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="typeDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="typeSaving" @click="saveType">保存</el-button>
      </template>
    </el-dialog>

    <!-- 新增 / 编辑字典项 -->
    <el-dialog v-model="dataDialogVisible" :title="dataDialogTitle" width="460px">
      <el-form :model="dataForm" label-width="90px">
        <el-form-item label="显示名称" required>
          <el-input v-model="dataForm.label" maxlength="100" placeholder="如：个人" />
        </el-form-item>
        <el-form-item label="存储值" required>
          <el-input v-model="dataForm.value" maxlength="100" placeholder="如：0 / R2 / SUBMIT" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="dataForm.sort" :min="0" :max="9999" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="dataForm.remark" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dataDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="dataSaving" @click="saveData">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.dict-layout {
  display: flex;
  gap: 16px;
  align-items: flex-start;
}

.type-pane {
  width: 340px;
  flex-shrink: 0;
  padding: 16px;
  min-width: 0;
}

.data-pane {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  padding: 16px;
}

.pane-toolbar {
  display: flex;
  gap: 10px;
  align-items: center;
  margin-bottom: 12px;
}

.pane-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-1);
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.type-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border);
}

.type-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}

.type-remark {
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--text-3);
}

.value-code {
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: 12px;
  background: var(--surface-2);
  border: 1px solid var(--border);
  border-radius: 4px;
  padding: 1px 6px;
}

:deep(.current-type) {
  cursor: pointer;
}

:deep(.el-table__row) {
  cursor: pointer;
}
</style>
