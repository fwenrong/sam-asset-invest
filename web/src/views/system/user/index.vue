<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  createUser,
  getRoleList,
  getUserPage,
  resetUserPassword,
  unlockUser,
  updateUser,
  updateUserStatus,
  type RoleRow,
  type UserRow,
  type UserSave,
} from '@/api/system'

const userStore = useUserStore()

const loading = ref(false)
const rows = ref<UserRow[]>([])
const total = ref(0)
const roles = ref<RoleRow[]>([])

const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', status: undefined as number | undefined })

const dialogVisible = ref(false)
const dialogTitle = ref('新增用户')
const form = reactive({
  id: undefined as string | undefined,
  username: '',
  nickname: '',
  mobile: '',
  email: '',
  orgCode: 'HQ',
  roleIds: [] as string[],
})

async function load() {
  loading.value = true
  try {
    const data = await getUserPage({ ...query })
    rows.value = data.list
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

async function loadRoles() {
  roles.value = await getRoleList()
}

function openCreate() {
  dialogTitle.value = '新增用户'
  Object.assign(form, { id: undefined, username: '', nickname: '', mobile: '', email: '', orgCode: 'HQ', roleIds: [] })
  dialogVisible.value = true
}

function openEdit(row: UserRow) {
  dialogTitle.value = '编辑用户'
  Object.assign(form, {
    id: row.id,
    username: row.username,
    nickname: row.nickname,
    mobile: row.mobile || '',
    email: row.email || '',
    orgCode: row.orgCode || 'HQ',
    roleIds: [...row.roleIds],
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.username?.trim()) {
    ElMessage.warning('请填写账号')
    return
  }
  if (!form.nickname?.trim()) {
    ElMessage.warning('请填写姓名')
    return
  }
  const payload: UserSave = {
    id: form.id,
    username: form.username.trim(),
    nickname: form.nickname.trim(),
    mobile: form.mobile?.trim() || undefined,
    email: form.email?.trim() || undefined,
    orgCode: form.orgCode?.trim() || 'HQ',
    roleIds: form.roleIds,
  }
  if (form.id) {
    await updateUser(payload)
  } else {
    await createUser(payload)
    ElMessage.info('初始密码为 Sam@2026!，首次登录后需修改密码')
  }
  dialogVisible.value = false
  await load()
}

async function toggleStatus(row: UserRow) {
  const next = row.status === 0 ? 1 : 0
  try {
    await ElMessageBox.confirm(`确认${next === 1 ? '停用' : '启用'}用户「${row.nickname}」？`, '提示', {
      type: 'warning',
    })
  } catch (err) {
    if (err === 'cancel' || err === 'close') return
    throw err
  }
  await updateUserStatus(row.id, next)
  await load()
}

async function resetPwd(row: UserRow) {
  let value = ''
  try {
    const res = await ElMessageBox.prompt(
      `为「${row.nickname}」设置新密码（8~32 位，需含大小写字母、数字和特殊字符）`,
      '重置密码',
      {
        inputType: 'password',
        inputValidator: (v: string) =>
          (v && v.length >= 8 && v.length <= 32) || '长度需在 8-32 位之间，且含大小写字母/数字/特殊字符',
      },
    )
    value = res.value
  } catch (err) {
    if (err === 'cancel' || err === 'close') return
    throw err
  }
  await resetUserPassword(row.id, value)
  ElMessage.success('密码已重置，用户下次登录需改密')
}

async function onUnlock(row: UserRow) {
  await unlockUser(row.id)
  ElMessage.success(`已解锁账号 ${row.username}`)
  await load()
}

onMounted(() => {
  load()
  loadRoles()
})
</script>

<template>
  <div class="page">
    <div class="toolbar card">
      <el-input
        v-model="query.keyword"
        placeholder="用户名 / 姓名"
        clearable
        style="width: 220px"
        @keyup.enter="load"
      />
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 120px">
        <el-option label="启用" :value="0" />
        <el-option label="停用" :value="1" />
      </el-select>
      <el-button type="primary" @click="load">查询</el-button>
      <el-button v-if="userStore.hasPerm('system:user:save')" type="primary" plain @click="openCreate">
        新增用户
      </el-button>
    </div>

    <div class="table card">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="username" label="账号" width="140" />
        <el-table-column prop="nickname" label="姓名" width="140" />
        <el-table-column label="所属机构" width="110">
          <template #default="{ row }">
            <el-tag size="small" type="info">{{ (row as UserRow).orgCode || 'HQ' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="mobile" label="手机号" width="150" />
        <el-table-column prop="email" label="邮箱" min-width="180" />
        <el-table-column label="角色" width="160">
          <template #default="{ row }">
            {{ row.roleIds.map((id: string) => roles.find((r) => r.id === id)?.name || id).join('、') }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'success' : 'danger'" size="small">
              {{ row.status === 0 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="安全保护" width="160">
          <template #default="{ row }">
            <div style="display: flex; gap: 4px; flex-wrap: wrap">
              <el-tag :type="(row as UserRow).mfaEnabled === 1 ? 'success' : 'info'" size="small">
                {{ (row as UserRow).mfaEnabled === 1 ? 'MFA已开' : 'MFA未开' }}
              </el-tag>
              <el-tag v-if="(row as UserRow).locked" type="warning" size="small">
                锁定 {{ (row as UserRow).lockRemainMinutes }}m
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="170" />
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button v-if="userStore.hasPerm('system:user:save')" link type="primary" @click="openEdit(row as UserRow)">
              编辑
            </el-button>
            <el-button v-if="userStore.hasPerm('system:user:reset-pwd')" link type="warning" @click="resetPwd(row as UserRow)">
              重置密码
            </el-button>
            <el-button
              v-if="userStore.hasPerm('system:user:save') && (row as UserRow).locked"
              link
              type="success"
              @click="onUnlock(row as UserRow)"
            >
              解锁
            </el-button>
            <el-button v-if="userStore.hasPerm('system:user:save')" link :type="(row as UserRow).status === 0 ? 'danger' : 'success'" @click="toggleStatus(row as UserRow)">
              {{ (row as UserRow).status === 0 ? '停用' : '启用' }}
            </el-button>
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

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="480px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="用户名" required>
          <el-input v-model="form.username" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="姓名" required>
          <el-input v-model="form.nickname" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.mobile" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="form.email" />
        </el-form-item>
        <el-form-item label="所属机构">
          <el-input v-model="form.orgCode" placeholder="例如 HQ / SH_BRANCH" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleIds" multiple style="width: 100%">
            <el-option v-for="r in roles" :key="r.id" :label="r.name" :value="r.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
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
</style>
