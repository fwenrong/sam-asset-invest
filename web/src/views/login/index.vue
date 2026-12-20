<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { User, Lock, Key } from '@element-plus/icons-vue'
import { getCaptcha, login, verifyMfa, type LoginResp } from '@/api/auth'
import { useUserStore } from '@/stores/user'
import logoUrl from '@/assets/logo.png'
import loginHeroUrl from '@/assets/login-hero.jpg'

const userStore = useUserStore()
const router = useRouter()
const route = useRoute()

const formRef = ref<FormInstance>()
const loading = ref(false)
const form = reactive({
  username: 'admin',
  password: 'admin123',
  captchaId: '',
  captchaCode: '',
})

const captchaImg = ref('')
const captchaLoading = ref(false)

async function refreshCaptcha() {
  captchaLoading.value = true
  try {
    const res = await getCaptcha(form.username)
    form.captchaId = res.captchaId
    form.captchaCode = res.defaultCode || ''
    captchaImg.value = res.imageBase64
  } finally {
    captchaLoading.value = false
  }
}

/* ---------- MFA 二次认证弹窗 ---------- */
const mfaVisible = ref(false)
const mfaLoading = ref(false)
const mfaTicket = ref('')
const mfaCode = ref('')

const DEMO_ACCOUNTS = [
  { label: '超级管理员', username: 'admin', password: 'admin123' },
  { label: '交易岗', username: 'trade01', password: 'sam@2026' },
  { label: '清算岗', username: 'settle01', password: 'sam@2026' },
  { label: 'TA 登记岗', username: 'ta01', password: 'sam@2026' },
]

function fillAccount(acc: (typeof DEMO_ACCOUNTS)[number]) {
  form.username = acc.username
  form.password = acc.password
}

const rules: FormRules = {
  username: [{ required: true, message: '请输入操作员账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入登录密码', trigger: 'blur' }],
  captchaCode: [{ required: true, message: '请输入图形验证码', trigger: 'blur' }],
}

async function finishLogin(res: LoginResp) {
  if (!res.tokenValue) return
  userStore.setToken(res.tokenValue)
  await userStore.loadPermissionInfo()
  if (res.passwordExpired || res.mustChangePassword) {
    ElMessage.warning('当前密码已过期或为初始重置密码，请前往个人中心修改')
    router.push('/profile')
    return
  }
  if (res.passwordExpiringSoon) {
    ElMessage.warning(`欢迎，${userStore.nickname}（密码将在 ${res.passwordExpireDaysLeft ?? 0} 天后过期）`)
  } else {
    ElMessage.success(`欢迎，${userStore.nickname}`)
  }
  const redirect = (route.query.redirect as string) || '/dashboard'
  router.push(redirect)
}

async function onSubmit() {
  if (formRef.value) {
    const valid = await formRef.value.validate().catch(() => false)
    if (!valid) return
  }
  loading.value = true
  try {
    const res = await login({
      username: form.username.trim(),
      password: form.password,
      captchaId: form.captchaId,
      captchaCode: form.captchaCode.trim(),
    })
    if (res.mfaRequired && res.mfaTicket) {
      mfaTicket.value = res.mfaTicket
      mfaCode.value = ''
      mfaVisible.value = true
      return
    }
    await finishLogin(res)
  } catch {
    await refreshCaptcha()
  } finally {
    loading.value = false
  }
}

async function onSubmitMfa() {
  if (!mfaCode.value.trim()) {
    ElMessage.warning('请输入 6 位动态口令')
    return
  }
  mfaLoading.value = true
  try {
    const res = await verifyMfa({ mfaTicket: mfaTicket.value, mfaCode: mfaCode.value.trim() })
    mfaVisible.value = false
    await finishLogin(res)
  } finally {
    mfaLoading.value = false
  }
}

onMounted(() => {
  refreshCaptcha()
})
</script>

<template>
  <div class="login-shell">
    <!-- 左侧：金融建筑主视觉形象区 -->
    <section class="hero-pane" :style="{ backgroundImage: `url(${loginHeroUrl})` }">
      <div class="hero-scrim" />
      <div class="hero-content">
        <div class="brand-lockup">
          <div class="brand-logo"><img :src="logoUrl" alt="汇盈通" /></div>
          <div>
            <div class="brand-name">汇盈通 · SAM</div>
            <div class="brand-sub">机构基金运营与实时交易清算系统</div>
          </div>
        </div>

        <div class="hero-footer">
          <h1 class="hero-headline">稳健、可追溯、原子化的基金资产运营核心</h1>
          <p class="hero-desc">
            统一承载申赎柜台、T+1 份额确认登记、资金清算与银行专户流水核对，严格执行分位整数账务与岗位权责分离。
          </p>
          <div class="spec-grid">
            <div class="spec-item">
              <div class="spec-k">账务精度</div>
              <div class="spec-v mono">BIGINT 分位整型</div>
            </div>
            <div class="spec-item">
              <div class="spec-k">并发控制</div>
              <div class="spec-v mono">行锁原子 · 状态守卫</div>
            </div>
            <div class="spec-item">
              <div class="spec-k">日终核对</div>
              <div class="spec-v mono">台账 ⇄ 持仓零差异</div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- 右侧：纯净专业认证表单区 -->
    <section class="auth-pane">
      <div class="auth-box">
        <div class="auth-header">
          <div class="auth-eyebrow">INSTITUTIONAL WORKSPACE</div>
          <h2 class="auth-title">运营工作台身份认证</h2>
          <p class="auth-subtitle">请使用已分配岗位权限的操作员账号登录系统</p>
        </div>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          size="large"
          class="auth-form"
          @keyup.enter="onSubmit"
        >
          <el-form-item label="操作员账号" prop="username">
            <el-input v-model="form.username" placeholder="请输入账号" :prefix-icon="User" />
          </el-form-item>
          <el-form-item label="登录密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              show-password
              placeholder="请输入密码"
              :prefix-icon="Lock"
            />
          </el-form-item>
          <el-form-item label="图形验证码" prop="captchaCode">
            <div class="captcha-row">
              <el-input
                v-model="form.captchaCode"
                placeholder="输入右侧字符（忽略大小写）"
                :prefix-icon="Key"
                maxlength="6"
              />
              <button
                type="button"
                class="captcha-box"
                title="点击刷新验证码"
                :disabled="captchaLoading"
                @click="refreshCaptcha"
              >
                <img v-if="captchaImg" :src="captchaImg" alt="图形验证码" />
                <span v-else class="captcha-loading">加载中</span>
              </button>
            </div>
          </el-form-item>
          <el-button type="primary" class="login-btn" :loading="loading" @click="onSubmit">
            进入运营工作台
          </el-button>
        </el-form>

        <el-dialog v-model="mfaVisible" title="双因素身份验证（MFA）" width="400px" :close-on-click-modal="false">
          <div style="font-size: 12.5px; color: var(--text-2); margin-bottom: 12px">
            当前账号已开启 TOTP 动态口令保护，请输入身份验证器 App 中显示的 6 位验证码。
          </div>
          <el-input
            v-model="mfaCode"
            placeholder="请输入 6 位动态口令"
            maxlength="6"
            size="large"
            class="mono"
            @keyup.enter="onSubmitMfa"
          />
          <template #footer>
            <el-button @click="mfaVisible = false">取消</el-button>
            <el-button type="primary" :loading="mfaLoading" @click="onSubmitMfa">验证并登录</el-button>
          </template>
        </el-dialog>

        <div class="demo-panel">
          <div class="demo-title">演示岗位快捷填充（虚构演示环境）</div>
          <div class="demo-chips">
            <button
              v-for="acc in DEMO_ACCOUNTS"
              :key="acc.username"
              type="button"
              class="demo-chip"
              :class="{ active: form.username === acc.username }"
              @click="fillAccount(acc)"
            >
              <span class="demo-role">{{ acc.label }}</span>
              <span class="demo-user mono">{{ acc.username }}</span>
            </button>
          </div>
        </div>

        <div class="auth-foot">SAM Smart Asset Manage · 权限受 Sa-Token RBAC 保护</div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.login-shell {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 1.25fr 1fr;
  background: var(--surface);
}

/* 左侧建筑形象面板 */
.hero-pane {
  position: relative;
  background-color: var(--ink-900);
  background-size: cover;
  background-position: center;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.hero-scrim {
  position: absolute;
  inset: 0;
  background: linear-gradient(
    180deg,
    rgba(15, 23, 42, 0.72) 0%,
    rgba(15, 23, 42, 0.48) 45%,
    rgba(15, 23, 42, 0.92) 100%
  );
}

.hero-content {
  position: relative;
  z-index: 1;
  flex: 1;
  padding: 40px 48px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  color: #f8fafc;
}

.brand-lockup {
  display: flex;
  align-items: center;
  gap: 14px;
}

.brand-logo {
  width: 44px;
  height: 44px;
  border-radius: 6px;
  overflow: hidden;
  border: 1px solid rgba(198, 139, 44, 0.45);
  flex-shrink: 0;
}

.brand-logo img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transform: scale(1.35);
}

.brand-name {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 1.5px;
  color: #ffffff;
}

.brand-sub {
  font-size: 12px;
  color: #cbd5e1;
  margin-top: 2px;
}

.hero-footer {
  max-width: 540px;
}

.hero-headline {
  margin: 0 0 12px;
  font-size: 26px;
  line-height: 1.35;
  font-weight: 600;
  color: #ffffff;
  letter-spacing: 0.4px;
}

.hero-desc {
  margin: 0 0 28px;
  font-size: 13.5px;
  line-height: 1.7;
  color: #cbd5e1;
}

.spec-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  padding-top: 20px;
  border-top: 1px solid rgba(255, 255, 255, 0.14);
}

.spec-k {
  font-size: 11px;
  color: #94a3b8;
  margin-bottom: 4px;
}

.spec-v {
  font-size: 12.5px;
  font-weight: 600;
  color: #e2e8f0;
}

/* 右侧认证表单区 */
.auth-pane {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 48px;
  background: var(--surface);
  border-left: 1px solid var(--border);
}

.auth-box {
  width: 100%;
  max-width: 380px;
}

.auth-header {
  margin-bottom: 28px;
}

.auth-eyebrow {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 1.2px;
  color: var(--gold-500);
  margin-bottom: 8px;
}

.auth-title {
  margin: 0;
  font-size: 22px;
  font-weight: 600;
  color: var(--text-1);
}

.auth-subtitle {
  margin: 6px 0 0;
  font-size: 12.5px;
  color: var(--text-2);
}

.auth-form :deep(.el-form-item__label) {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-1);
  padding-bottom: 6px;
}

.login-btn {
  width: 100%;
  height: 42px;
  margin-top: 8px;
  font-size: 14px;
  font-weight: 600;
  background: var(--blue-600);
  border-color: var(--blue-600);
}

.login-btn:hover {
  background: var(--blue-700);
  border-color: var(--blue-700);
}

.captcha-row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
}

.captcha-box {
  flex-shrink: 0;
  width: 128px;
  height: 42px;
  padding: 0;
  border: 1px solid var(--border);
  border-radius: 6px;
  background: #f8fafc;
  cursor: pointer;
  overflow: hidden;
  display: grid;
  place-items: center;
}

.captcha-box img {
  width: 100%;
  height: 100%;
  display: block;
}

.captcha-loading {
  font-size: 11px;
  color: var(--text-3);
}

.demo-panel {
  margin-top: 26px;
  padding-top: 20px;
  border-top: 1px solid var(--border);
}

.demo-title {
  font-size: 11.5px;
  color: var(--text-3);
  margin-bottom: 10px;
}

.demo-chips {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px;
}

.demo-chip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 7px 10px;
  border-radius: var(--radius-s);
  border: 1px solid var(--border);
  background: var(--surface-2);
  cursor: pointer;
  transition: all 0.15s;
}

.demo-chip:hover {
  border-color: var(--border-strong);
  background: var(--surface-hover);
}

.demo-chip.active {
  border-color: var(--blue-600);
  background: var(--blue-50);
}

.demo-role {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-1);
}

.demo-user {
  font-size: 11px;
  color: var(--text-2);
}

.auth-foot {
  margin-top: 24px;
  font-size: 11px;
  color: var(--text-3);
  text-align: center;
}

@media (max-width: 960px) {
  .login-shell {
    grid-template-columns: 1fr;
  }
  .hero-pane {
    display: none;
  }
  .auth-pane {
    border-left: none;
    padding: 32px 24px;
  }
}
</style>
