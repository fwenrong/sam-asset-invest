<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  changeOwnPassword,
  disableOwnMfa,
  enableOwnMfa,
  getProfile,
  setupOwnMfa,
  updateProfile,
  type MfaSetupInfo,
  type ProfileInfo,
} from '@/api/system'

const userStore = useUserStore()
const loading = ref(false)
const profile = ref<ProfileInfo | null>(null)

const baseForm = reactive({
  nickname: '',
  mobile: '',
  email: '',
})
const baseSaving = ref(false)

const pwdForm = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: '',
})
const pwdSaving = ref(false)

const pwdChecks = computed(() => {
  const p = pwdForm.newPassword
  return [
    { label: '长度 8~32 位', pass: p.length >= 8 && p.length <= 32 },
    { label: '包含大写与小写字母', pass: /[A-Z]/.test(p) && /[a-z]/.test(p) },
    { label: '包含数字', pass: /\d/.test(p) },
    { label: '包含特殊字符', pass: /[^A-Za-z0-9\s]/.test(p) },
  ]
})

const mfaSetup = ref<MfaSetupInfo | null>(null)
const mfaEnableCode = ref('')
const mfaBusy = ref(false)
const mfaDisableForm = reactive({
  password: '',
  code: '',
})

async function loadProfile() {
  loading.value = true
  try {
    const data = await getProfile()
    profile.value = data
    baseForm.nickname = data.nickname
    baseForm.mobile = data.mobile || ''
    baseForm.email = data.email || ''
  } finally {
    loading.value = false
  }
}

async function onSaveBase() {
  if (!baseForm.nickname.trim()) {
    ElMessage.warning('姓名不能为空')
    return
  }
  baseSaving.value = true
  try {
    await updateProfile({
      nickname: baseForm.nickname.trim(),
      mobile: baseForm.mobile.trim() || undefined,
      email: baseForm.email.trim() || undefined,
    })
    ElMessage.success('个人资料已更新')
    await Promise.all([loadProfile(), userStore.loadPermissionInfo()])
  } finally {
    baseSaving.value = false
  }
}

async function onChangePassword() {
  if (!pwdForm.oldPassword || !pwdForm.newPassword) {
    ElMessage.warning('请填写原密码与新密码')
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  pwdSaving.value = true
  try {
    await changeOwnPassword({
      oldPassword: pwdForm.oldPassword,
      newPassword: pwdForm.newPassword,
    })
    ElMessage.success('登录密码已更新')
    pwdForm.oldPassword = ''
    pwdForm.newPassword = ''
    pwdForm.confirmPassword = ''
    await Promise.all([loadProfile(), userStore.loadPermissionInfo()])
  } finally {
    pwdSaving.value = false
  }
}

async function onStartMfaSetup() {
  mfaBusy.value = true
  try {
    mfaSetup.value = await setupOwnMfa()
    mfaEnableCode.value = ''
  } finally {
    mfaBusy.value = false
  }
}

async function onConfirmEnableMfa() {
  if (!mfaEnableCode.value.trim()) {
    ElMessage.warning('请输入验证器中的 6 位动态口令')
    return
  }
  mfaBusy.value = true
  try {
    await enableOwnMfa(mfaEnableCode.value.trim())
    ElMessage.success('MFA 双因素认证已启用')
    mfaSetup.value = null
    mfaEnableCode.value = ''
    await Promise.all([loadProfile(), userStore.loadPermissionInfo()])
  } finally {
    mfaBusy.value = false
  }
}

async function onDisableMfa() {
  if (!mfaDisableForm.password || !mfaDisableForm.code.trim()) {
    ElMessage.warning('请输入当前密码和 6 位动态口令')
    return
  }
  mfaBusy.value = true
  try {
    await disableOwnMfa({
      password: mfaDisableForm.password,
      code: mfaDisableForm.code.trim(),
    })
    ElMessage.success('MFA 双因素认证已停用')
    mfaDisableForm.password = ''
    mfaDisableForm.code = ''
    await Promise.all([loadProfile(), userStore.loadPermissionInfo()])
  } finally {
    mfaBusy.value = false
  }
}

function copySecret() {
  if (!mfaSetup.value?.secret) return
  navigator.clipboard?.writeText(mfaSetup.value.secret)
  ElMessage.success('密钥已复制到剪贴板')
}

onMounted(loadProfile)
</script>

<template>
  <div class="profile-grid" v-loading="loading">
    <!-- 左列：个人档案 + 安全态势 -->
    <div class="card panel">
      <div class="panel-head">
        <div class="panel-title">个人档案与账号安全态势</div>
      </div>

      <el-descriptions v-if="profile" :column="2" border size="small" style="margin-bottom: 16px">
        <el-descriptions-item label="操作员账号">
          <span class="mono">{{ profile.username }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="岗位角色">
          {{ profile.roleNames.join('、') || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="上次改密时间">
          {{ profile.passwordUpdateTime || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="密码有效期">
          <span
            class="status-pill"
            :class="profile.passwordExpired ? 'warn' : profile.passwordExpiringSoon ? 'info' : 'ok'"
          >
            <span class="dot" />
            {{
              profile.passwordExpired
                ? '已过期/需修改'
                : `剩余 ${profile.passwordExpireDaysLeft} 天`
            }}
          </span>
        </el-descriptions-item>
        <el-descriptions-item label="MFA 双因素">
          <span class="status-pill" :class="profile.mfaEnabled ? 'ok' : 'warn'">
            <span class="dot" />{{ profile.mfaEnabled ? '已启用（TOTP）' : '未开启' }}
          </span>
        </el-descriptions-item>
        <el-descriptions-item label="账号创建时间">{{ profile.createTime }}</el-descriptions-item>
      </el-descriptions>

      <div class="sub-title">基本资料维护</div>
      <el-form label-width="76px" style="max-width: 440px">
        <el-form-item label="姓名" required>
          <el-input v-model="baseForm.nickname" maxlength="30" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="baseForm.mobile" maxlength="20" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="baseForm.email" maxlength="50" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="baseSaving" @click="onSaveBase">保存资料</el-button>
        </el-form-item>
      </el-form>
    </div>

    <!-- 右列：密码修改 + MFA 双因素配置 -->
    <div class="right-col">
      <div class="card panel">
        <div class="panel-head">
          <div class="panel-title">修改登录密码</div>
          <span v-if="profile" class="policy-tip">{{ profile.passwordPolicyDesc }}</span>
        </div>
        <el-form label-width="108px" style="max-width: 480px">
          <el-form-item label="原密码" required>
            <el-input v-model="pwdForm.oldPassword" type="password" show-password />
          </el-form-item>
          <el-form-item label="新密码" required>
            <el-input v-model="pwdForm.newPassword" type="password" show-password />
            <div class="pwd-rules">
              <span v-for="c in pwdChecks" :key="c.label" class="rule-chip" :class="{ ok: c.pass }">
                {{ c.pass ? '✓' : '·' }} {{ c.label }}
              </span>
            </div>
          </el-form-item>
          <el-form-item label="确认新密码" required>
            <el-input v-model="pwdForm.confirmPassword" type="password" show-password />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="pwdSaving" @click="onChangePassword">确认修改密码</el-button>
          </el-form-item>
        </el-form>
      </div>

      <div class="card panel">
        <div class="panel-head">
          <div class="panel-title">MFA 双因素认证（TOTP 动态口令）</div>
          <span class="status-pill" :class="profile?.mfaEnabled ? 'ok' : 'info'">
            <span class="dot" />{{ profile?.mfaEnabled ? '保护中' : '建议开启' }}
          </span>
        </div>

        <template v-if="!profile?.mfaEnabled">
          <p class="mfa-desc">
            绑定兼容 RFC 6238 的验证器（Google Authenticator / 微软 Authenticator / 阿里云 MFA）后，每次登录需额外输入 6 位动态口令。
          </p>
          <el-button v-if="!mfaSetup" type="primary" plain :loading="mfaBusy" @click="onStartMfaSetup">
            生成绑定二维码
          </el-button>

          <div v-else class="mfa-setup-box">
            <img :src="mfaSetup.qrImageBase64" alt="MFA 二维码" class="mfa-qr" />
            <div class="mfa-setup-right">
              <div class="secret-line">
                <span class="secret-label">手动录入密钥：</span>
                <code class="mono secret-code">{{ mfaSetup.secret }}</code>
                <el-button link type="primary" @click="copySecret">复制</el-button>
              </div>
              <div class="mfa-verify-row">
                <el-input
                  v-model="mfaEnableCode"
                  placeholder="输入验证器 6 位口令完成绑定"
                  maxlength="6"
                  style="width: 220px"
                />
                <el-button type="primary" :loading="mfaBusy" @click="onConfirmEnableMfa">验证并开启</el-button>
              </div>
            </div>
          </div>
        </template>

        <template v-else>
          <p class="mfa-desc">
            当前账号已受 MFA 双因素动态口令保护。如需换绑或关闭，请核验登录密码及当前动态口令：
          </p>
          <el-form inline>
            <el-form-item label="登录密码">
              <el-input v-model="mfaDisableForm.password" type="password" show-password style="width: 170px" />
            </el-form-item>
            <el-form-item label="动态口令">
              <el-input v-model="mfaDisableForm.code" maxlength="6" placeholder="6位数字" style="width: 120px" />
            </el-form-item>
            <el-form-item>
              <el-button type="danger" plain :loading="mfaBusy" @click="onDisableMfa">停用 MFA</el-button>
            </el-form-item>
          </el-form>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped>
@import '@/styles/list-page.css';

.profile-grid {
  display: grid;
  grid-template-columns: 1fr 1.15fr;
  gap: 14px;
  align-items: start;
}

.right-col {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.panel {
  padding: 16px 20px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 14px;
}

.panel-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-1);
}

.sub-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  margin: 8px 0 12px;
}

.policy-tip {
  font-size: 11.5px;
  color: var(--text-3);
}

.pwd-rules {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 6px;
}

.rule-chip {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 3px;
  background: var(--surface-2);
  color: var(--text-3);
  border: 1px solid var(--border);
}

.rule-chip.ok {
  background: var(--down-bg);
  color: var(--down);
  border-color: rgba(17, 130, 73, 0.25);
}

.mfa-desc {
  font-size: 12.5px;
  color: var(--text-2);
  margin: 0 0 12px;
}

.mfa-setup-box {
  display: flex;
  gap: 18px;
  align-items: center;
  padding: 14px;
  border-radius: 6px;
  background: var(--surface-2);
  border: 1px solid var(--border);
}

.mfa-qr {
  width: 148px;
  height: 148px;
  border-radius: 4px;
  border: 1px solid var(--border);
  background: #fff;
  flex-shrink: 0;
}

.mfa-setup-right {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.secret-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12px;
}

.secret-label {
  color: var(--text-2);
}

.secret-code {
  background: var(--surface);
  padding: 2px 8px;
  border: 1px solid var(--border);
  border-radius: 4px;
  color: var(--text-1);
}

.mfa-verify-row {
  display: flex;
  gap: 10px;
  align-items: center;
}

@media (max-width: 1100px) {
  .profile-grid {
    grid-template-columns: 1fr;
  }
}
</style>
