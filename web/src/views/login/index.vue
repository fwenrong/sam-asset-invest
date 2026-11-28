<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
import { login } from '@/api/auth'
import { useUserStore } from '@/stores/user'
import logoUrl from '@/assets/logo.png'

const userStore = useUserStore()
const router = useRouter()
const route = useRoute()

const formRef = ref<FormInstance>()
const loading = ref(false)
const form = reactive({ username: 'admin', password: 'admin123' })

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

async function onSubmit() {
  await formRef.value?.validate()
  loading.value = true
  try {
    const res = await login(form)
    userStore.setToken(res.tokenValue)
    await userStore.loadPermissionInfo()
    ElMessage.success(`欢迎，${userStore.nickname}`)
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.push(redirect)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-panel">
      <div class="login-brand">
        <div class="brand-logo"><img :src="logoUrl" alt="汇盈通" /></div>
        <div>
          <div class="brand-name">汇盈通</div>
          <div class="brand-sub">投资交易管理系统</div>
        </div>
      </div>

      <div class="login-card card">
        <div class="login-title">运营工作台登录</div>
        <el-form ref="formRef" :model="form" :rules="rules" size="large" @keyup.enter="onSubmit">
          <el-form-item prop="username">
            <el-input v-model="form.username" placeholder="用户名" :prefix-icon="User" />
          </el-form-item>
          <el-form-item prop="password">
            <el-input
              v-model="form.password"
              type="password"
              show-password
              placeholder="密码"
              :prefix-icon="Lock"
            />
          </el-form-item>
          <el-button type="primary" class="login-btn" :loading="loading" @click="onSubmit">
            登 录
          </el-button>
        </el-form>
        <div class="login-tip">
          演示账号：admin / admin123（超级管理员）<br />
          岗位账号：trade01 · settle01 · ta01（密码均为 sam@2026）｜数据为虚构演示数据
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background:
    radial-gradient(90% 70% at 80% 10%, rgba(46, 107, 255, 0.12), transparent 55%),
    radial-gradient(70% 60% at 10% 90%, rgba(232, 163, 61, 0.1), transparent 60%),
    linear-gradient(160deg, var(--ink-900), var(--ink-800));
}

.login-panel {
  display: flex;
  align-items: center;
  gap: 64px;
  padding: 40px;
}

.login-brand {
  display: flex;
  align-items: center;
  gap: 14px;
  color: #e6ecf5;
}

.brand-logo {
  width: 58px;
  height: 58px;
  border-radius: 15px;
  overflow: hidden;
  flex-shrink: 0;
  box-shadow: var(--shadow-2);
}

.brand-logo img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  /* 图片外围有深色底衬：放大裁切只保留品牌图形并放大汇字，圆角由容器接管 */
  transform: scale(1.35);
}

.brand-name {
  font-size: 26px;
  font-weight: 700;
  letter-spacing: 3px;
}

.brand-sub {
  font-size: 13px;
  color: rgba(230, 236, 245, 0.6);
  letter-spacing: 2px;
  margin-top: 4px;
}

.login-card {
  width: 360px;
  padding: 32px;
}

.login-title {
  font-size: 17px;
  font-weight: 600;
  margin-bottom: 22px;
}

.login-btn {
  width: 100%;
  margin-top: 6px;
  background: linear-gradient(135deg, var(--blue-600), var(--blue-700));
  border: none;
}

.login-tip {
  margin-top: 14px;
  font-size: 11.5px;
  color: var(--text-3);
  text-align: center;
}
</style>
