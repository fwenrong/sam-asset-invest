<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { deleteMenu, getMenuTree, saveMenu, type MenuRow } from '@/api/system'

const userStore = useUserStore()

const TYPE_LABELS: Record<string, string> = { D: '目录', M: '菜单', B: '按钮' }
const TYPE_TAGS: Record<string, 'info' | 'success' | 'warning'> = { D: 'info', M: 'success', B: 'warning' }

const loading = ref(false)
const rows = ref<MenuRow[]>([])

const dialogVisible = ref(false)
const dialogTitle = ref('新增菜单')
const saving = ref(false)
const form = reactive({
  id: undefined as string | undefined,
  type: 'M' as 'D' | 'M' | 'B',
  parentId: '0' as string,
  name: '',
  permission: '',
  path: '',
  component: '',
  icon: '',
  sort: 0 as number,
  status: 0 as number,
})

/** 上级菜单选择：仅目录/菜单可作父级（按钮不能有子级），根节点为顶级 */
const parentOptions = computed(() => {
  const filterDM = (nodes: MenuRow[]): MenuRow[] =>
    nodes.filter((n) => n.type !== 'B').map((n) => ({ ...n, children: filterDM(n.children || []) }))
  return [{ id: '0', name: '顶级', type: 'D' as const, children: filterDM(rows.value || []) }]
})

const canHaveChildren = (row: MenuRow) => row.type !== 'B'

async function load() {
  loading.value = true
  try {
    rows.value = await getMenuTree()
  } finally {
    loading.value = false
  }
}

function openCreate(parent?: MenuRow) {
  dialogTitle.value = parent ? `新增子级 · ${parent.name}` : '新增菜单'
  Object.assign(form, {
    id: undefined,
    type: parent ? 'B' : 'M',
    parentId: parent ? parent.id : '0',
    name: '',
    permission: '',
    path: '',
    component: '',
    icon: '',
    sort: 0,
    status: 0,
  })
  dialogVisible.value = true
}

function openEdit(row: MenuRow) {
  dialogTitle.value = '编辑菜单'
  Object.assign(form, {
    id: row.id,
    type: row.type,
    parentId: row.parentId,
    name: row.name,
    permission: row.permission || '',
    path: row.path || '',
    component: row.component || '',
    icon: row.icon || '',
    sort: row.sort,
    status: row.status,
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写菜单名称')
    return
  }
  if (form.type === 'B' && !form.permission.trim()) {
    ElMessage.warning('按钮类型必须填写权限标识')
    return
  }
  saving.value = true
  try {
    await saveMenu({
      id: form.id,
      type: form.type,
      parentId: form.parentId,
      name: form.name.trim(),
      permission: form.permission.trim() || undefined,
      path: form.path.trim() || undefined,
      component: form.component.trim() || undefined,
      icon: form.icon.trim() || undefined,
      sort: form.sort,
      status: form.status,
    })
    ElMessage.success('已保存')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function onDelete(row: MenuRow) {
  await ElMessageBox.confirm(
    `确认删除「${row.name}」？${row.type === 'B' ? '删除后该按钮权限对所有未单独授权角色失效。' : '其下按钮/子菜单须先删除。'}`,
    '删除菜单',
    { type: 'warning' },
  )
  await deleteMenu(row.id)
  ElMessage.success('菜单已删除')
  await load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="toolbar card">
      <el-button @click="load">刷新</el-button>
      <el-button v-if="userStore.hasPerm('system:menu:save')" type="primary" plain @click="openCreate()">
        新增顶级菜单
      </el-button>
      <span class="menu-tip">目录=侧边栏分组，菜单=可导航页面，按钮=页面操作权限（type D/M/B）</span>
    </div>

    <div class="table card">
      <el-table
        v-loading="loading"
        :data="rows"
        row-key="id"
        :tree-props="{ children: 'children' }"
        default-expand-all
      >
        <el-table-column prop="name" label="名称" min-width="195" show-overflow-tooltip />
        <el-table-column label="类型" width="68" align="center">
          <template #default="{ row }">
            <el-tag :type="TYPE_TAGS[(row as MenuRow).type]" size="small">
              {{ TYPE_LABELS[(row as MenuRow).type] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="permission" label="权限标识" min-width="135" show-overflow-tooltip />
        <el-table-column prop="path" label="路由路径" min-width="115" show-overflow-tooltip />
        <el-table-column prop="component" label="组件" min-width="125" show-overflow-tooltip />
        <el-table-column prop="sort" label="排序" width="56" align="center" />
        <el-table-column label="状态" width="68" align="center">
          <template #default="{ row }">
            <el-tag :type="(row as MenuRow).status === 0 ? 'success' : 'danger'" size="small">
              {{ (row as MenuRow).status === 0 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="146" />
        <el-table-column v-if="userStore.hasPerm('system:menu:save')" label="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="canHaveChildren(row as MenuRow)"
              link
              type="primary"
              @click="openCreate(row as MenuRow)"
            >
              新增子级
            </el-button>
            <el-button link type="primary" @click="openEdit(row as MenuRow)">编辑</el-button>
            <el-button link type="danger" @click="onDelete(row as MenuRow)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新增 / 编辑 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="类型" required>
          <el-radio-group v-model="form.type">
            <el-radio value="D">目录</el-radio>
            <el-radio value="M">菜单</el-radio>
            <el-radio value="B">按钮</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="上级菜单" required>
          <el-tree-select
            v-model="form.parentId"
            :data="parentOptions"
            node-key="id"
            check-strictly
            :props="{ label: 'name', children: 'children' }"
            :disabled="!!form.id"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="form.name" maxlength="50" placeholder="如：客户管理 / 客户新增编辑" />
        </el-form-item>
        <el-form-item v-if="form.type === 'B'" label="权限标识" required>
          <el-input v-model="form.permission" maxlength="100" placeholder="如：customer:save" />
        </el-form-item>
        <el-form-item v-else label="权限标识">
          <el-input v-model="form.permission" maxlength="100" placeholder="目录/菜单一般留空" />
        </el-form-item>
        <el-form-item v-if="form.type !== 'B'" label="路由路径">
          <el-input v-model="form.path" maxlength="100" placeholder="如：/customer 或 customer" />
        </el-form-item>
        <el-form-item v-if="form.type === 'M'" label="组件路径">
          <el-input v-model="form.component" maxlength="100" placeholder="如：customer/index（views 下）" />
        </el-form-item>
        <el-form-item v-if="form.type !== 'B'" label="图标">
          <el-input v-model="form.icon" maxlength="50" placeholder="Element Plus 图标名，如 Avatar" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="999" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="0">启用</el-radio>
            <el-radio :value="1">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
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

.menu-tip {
  font-size: 11.5px;
  color: var(--text-3);
}

.table {
  margin-top: 16px;
  padding: 16px;
}
</style>
