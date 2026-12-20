<script setup lang="ts">
import { nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  assignRoleMenus,
  createRole,
  deleteRole,
  getRoleMenuIds,
  getRolePage,
  getMenuTree,
  updateRole,
  updateRoleStatus,
  type MenuRow,
  type RoleRow,
  type RoleSave,
} from '@/api/system'
import { listLedgerBooks, type FinLedgerBookRow } from '@/api/book'

const userStore = useUserStore()

const loading = ref(false)
const rows = ref<RoleRow[]>([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', status: undefined as number | undefined })

const dialogVisible = ref(false)
const dialogTitle = ref('新增角色')
const saving = ref(false)
const form = reactive({
  id: undefined as string | undefined,
  name: '',
  code: '',
  sort: 0 as number,
  dataScope: 'ALL',
  scopeProductTypes: [] as number[],
  scopeBookCodes: [] as string[],
  remark: '',
})
const books = ref<FinLedgerBookRow[]>([])

const PRODUCT_TYPE_OPTS = [
  { label: '股票型(0)', value: 0 },
  { label: '债券型(1)', value: 1 },
  { label: '混合型(2)', value: 2 },
  { label: '货币型(3)', value: 3 },
  { label: '指数型(4)', value: 4 },
  { label: 'QDII(5)', value: 5 },
]

/** 内置超级管理员：权限走 * 通配，后端拒绝一切变更 */
function isBuiltIn(row: RoleRow) {
  return row.code === 'super_admin'
}

async function load() {
  loading.value = true
  try {
    const [data, bookList] = await Promise.all([
      getRolePage({ ...query }),
      listLedgerBooks().catch(() => [] as FinLedgerBookRow[]),
    ])
    rows.value = data.list
    total.value = Number(data.total)
    books.value = bookList
  } finally {
    loading.value = false
  }
}

function openCreate() {
  dialogTitle.value = '新增角色'
  Object.assign(form, { id: undefined, name: '', code: '', sort: 0, dataScope: 'ALL', scopeProductTypes: [], scopeBookCodes: [], remark: '' })
  dialogVisible.value = true
}

function openEdit(row: RoleRow) {
  dialogTitle.value = '编辑角色'
  const pts = row.scopeProductTypes
    ? row.scopeProductTypes.split(',').map((s) => Number(s.trim())).filter((n) => !Number.isNaN(n))
    : []
  const bks = row.scopeBookCodes
    ? row.scopeBookCodes.split(',').map((s) => s.trim()).filter(Boolean)
    : []
  Object.assign(form, {
    id: row.id,
    name: row.name,
    code: row.code,
    sort: row.sort,
    dataScope: row.dataScope || 'ALL',
    scopeProductTypes: pts,
    scopeBookCodes: bks,
    remark: row.remark || '',
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.name.trim() || !form.code.trim()) {
    ElMessage.warning('请填写角色名称与编码')
    return
  }
  saving.value = true
  try {
    const payload: RoleSave = {
      id: form.id,
      name: form.name.trim(),
      code: form.code.trim(),
      sort: form.sort,
      dataScope: form.dataScope,
      scopeProductTypes: form.scopeProductTypes.length ? form.scopeProductTypes.join(',') : '',
      scopeBookCodes: form.scopeBookCodes.length ? form.scopeBookCodes.join(',') : '',
      remark: form.remark || undefined,
    }
    if (form.id) {
      await updateRole(payload)
    } else {
      await createRole(payload)
    }
    ElMessage.success('已保存')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: RoleRow) {
  const next = row.status === 0 ? 1 : 0
  await ElMessageBox.confirm(`确认${next === 1 ? '停用' : '启用'}角色「${row.name}」？停用后其用户的角色与权限立即失效。`, '提示', {
    type: 'warning',
  })
  await updateRoleStatus(row.id, next)
  await load()
}

async function onDelete(row: RoleRow) {
  await ElMessageBox.confirm(
    `确认删除角色「${row.name}（${row.code}）」？删除后其菜单授权关系一并清除，且不可恢复。`,
    '删除角色',
    { type: 'warning' },
  )
  await deleteRole(row.id)
  ElMessage.success('角色已删除')
  await load()
}

/* ---------- 菜单权限分配 ---------- */
const assignVisible = ref(false)
const assignRole = ref<RoleRow | null>(null)
const assignSaving = ref(false)
const menuTree = ref<MenuRow[]>([])
/** el-tree 勾选集合（仅声明用到的公共方法，避免类型依赖） */
const treeRef = ref<{
  setCheckedKeys: (keys: Array<string | number>) => void
  getCheckedKeys: () => Array<string | number>
  getHalfCheckedKeys: () => Array<string | number>
  filter: (value: string) => void
} | null>(null)
const menuFilterText = ref('')

async function openAssign(row: RoleRow) {
  assignRole.value = row
  assignVisible.value = true
  menuFilterText.value = ''
  const [tree, menuIds] = await Promise.all([getMenuTree(), getRoleMenuIds(row.id)])
  menuTree.value = tree
  await nextTick()
  // 只勾选叶子（按钮/无子节点项），父级由 el-tree 依勾选状态推导，保存时合并半选父级
  const leafIds = collectLeafIds(tree)
  treeRef.value?.setCheckedKeys(menuIds.filter((id) => leafIds.has(id)))
}

/** 收集菜单树中无子节点的节点 ID（叶子 = 按钮或空目录） */
function collectLeafIds(nodes: MenuRow[], acc = new Set<string>()): Set<string> {
  for (const node of nodes) {
    if (!node.children || node.children.length === 0) {
      acc.add(node.id)
    } else {
      collectLeafIds(node.children, acc)
    }
  }
  return acc
}

function filterMenuNode(value: string, data: MenuRow): boolean {
  if (!value) return true
  return data.name.includes(value) || (data.permission || '').includes(value)
}

async function saveAssign() {
  if (!assignRole.value || !treeRef.value) return
  assignSaving.value = true
  try {
    // 半选父级（目录/菜单）必须一并提交，否则导航树不会出现该父级
    const keys = [...treeRef.value.getCheckedKeys(), ...treeRef.value.getHalfCheckedKeys()]
    await assignRoleMenus(assignRole.value.id, keys.map(String))
    ElMessage.success(`角色「${assignRole.value.name}」菜单权限已更新`)
    assignVisible.value = false
  } finally {
    assignSaving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="角色名称 / 编码"
        clearable
        style="width: 220px"
        @keyup.enter="load"
      />
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 120px">
        <el-option label="启用" :value="0" />
        <el-option label="停用" :value="1" />
      </el-select>
      <el-button type="primary" @click="load">查询</el-button>
      <el-button v-if="userStore.hasPerm('system:role:save')" type="primary" plain @click="openCreate">
        新增角色
      </el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="name" label="角色名称" width="145" show-overflow-tooltip>
          <template #default="{ row }">
            {{ (row as RoleRow).name }}
            <el-tag v-if="isBuiltIn(row as RoleRow)" size="small" type="info" style="margin-left: 4px">内置</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="code" label="编码" width="128" show-overflow-tooltip />
        <el-table-column label="数据范围" width="115">
          <template #default="{ row }">
            <el-tag size="small" :type="(row as RoleRow).dataScope === 'ALL' || !(row as RoleRow).dataScope ? 'success' : 'warning'">
              {{ { ALL: '全部机构', ORG: '本机构', SELF: '仅本人' }[(row as RoleRow).dataScope || 'ALL'] }}
            </el-tag>
            <span v-if="(row as RoleRow).scopeProductTypes" style="margin-left: 4px; font-size: 12px; color: var(--text-3)">
              产品线:[{{ (row as RoleRow).scopeProductTypes }}]
            </span>
            <span v-if="(row as RoleRow).scopeBookCodes" style="margin-left: 4px; font-size: 12px; color: var(--text-3)">
              账套:[{{ (row as RoleRow).scopeBookCodes }}]
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="sort" label="排序" width="60" align="center" />
        <el-table-column label="状态" width="70" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as RoleRow).status === 0 ? 'success' : 'danger'" size="small">
              {{ (row as RoleRow).status === 0 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="140" show-overflow-tooltip />
        <el-table-column prop="createTime" label="创建时间" width="150" />
        <el-table-column label="操作" width="215" fixed="right">
          <template #default="{ row }">
            <template v-if="!isBuiltIn(row as RoleRow) && userStore.hasPerm('system:role:save')">
              <el-button link type="primary" @click="openEdit(row as RoleRow)">编辑</el-button>
              <el-button link type="primary" @click="openAssign(row as RoleRow)">菜单权限</el-button>
              <el-button
                link
                :type="(row as RoleRow).status === 0 ? 'danger' : 'success'"
                @click="toggleStatus(row as RoleRow)"
              >
                {{ (row as RoleRow).status === 0 ? '停用' : '启用' }}
              </el-button>
              <el-button link type="danger" @click="onDelete(row as RoleRow)">删除</el-button>
            </template>
            <span v-else-if="isBuiltIn(row as RoleRow)" class="builtin-tip">拥有全部权限</span>
          </template>
        </el-table-column>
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

    <!-- 新增 / 编辑 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="480px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="角色名称" required>
          <el-input v-model="form.name" maxlength="30" placeholder="如：清算专员" />
        </el-form-item>
        <el-form-item label="角色编码" required>
          <el-input v-model="form.code" placeholder="小写字母/数字/下划线，如 settle_special" maxlength="50" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="999" />
        </el-form-item>
        <el-form-item label="数据范围">
          <el-select v-model="form.dataScope" style="width: 100%">
            <el-option label="ALL（全部机构）" value="ALL" />
            <el-option label="ORG（仅本机构）" value="ORG" />
            <el-option label="SELF（仅本人经办）" value="SELF" />
          </el-select>
        </el-form-item>
        <el-form-item label="限定产品线">
          <el-select v-model="form.scopeProductTypes" multiple clearable placeholder="留空表示不限全部产品类型" style="width: 100%">
            <el-option v-for="o in PRODUCT_TYPE_OPTS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="限定账套">
          <el-select v-model="form.scopeBookCodes" multiple clearable allow-create filterable placeholder="留空表示按用户所属机构默认账套" style="width: 100%">
            <el-option v-for="b in books" :key="b.bookCode" :label="`${b.bookCode} · ${b.bookName}`" :value="b.bookCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <!-- 菜单权限分配 -->
    <el-dialog :title="`菜单权限 · ${assignRole?.name || ''}`" width="520px" :model-value="assignVisible" @update:model-value="assignVisible = $event">
      <el-input
        v-model="menuFilterText"
        placeholder="输入菜单/权限标识过滤"
        clearable
        style="margin-bottom: 10px"
        @input="treeRef?.filter(menuFilterText)"
      />
      <div class="tree-box">
        <el-tree
          ref="treeRef"
          :data="menuTree"
          node-key="id"
          show-checkbox
          default-expand-all
          :props="{ label: 'name', children: 'children' }"
          :filter-node-method="(value: unknown, data: unknown) => filterMenuNode(String(value), data as MenuRow)"
        />
      </div>
      <div class="assign-tip">半选的目录/菜单会一并保存，确保导航完整；变更对新登录会话生效。</div>
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" :loading="assignSaving" @click="saveAssign">保存授权</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar {
  padding: 14px 16px;
  display: flex;
  gap: 10px;
  align-items: center;
}

.table {
  margin-top: 16px;
  padding: 16px;
}

.builtin-tip {
  font-size: 12px;
  color: var(--text-3);
}

.tree-box {
  max-height: 360px;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 8px;
}

.assign-tip {
  margin-top: 10px;
  font-size: 11.5px;
  color: var(--text-3);
}
</style>
