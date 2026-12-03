import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { PermissionInfo, MenuTreeNode } from '@/api/auth'
import { getPermissionInfo } from '@/api/auth'

const TOKEN_KEY = 'sam_token'

export const useUserStore = defineStore('user', () => {
  const token = ref<string>(localStorage.getItem(TOKEN_KEY) || '')
  const nickname = ref('')
  const username = ref('')
  const roles = ref<string[]>([])
  const permissions = ref<string[]>([])
  const menus = ref<MenuTreeNode[]>([])
  const mfaEnabled = ref(false)
  const passwordExpired = ref(false)
  const passwordExpiringSoon = ref(false)
  const passwordExpireDaysLeft = ref<number | undefined>(undefined)
  const mustChangePassword = ref(false)

  function setToken(value: string) {
    token.value = value
    localStorage.setItem(TOKEN_KEY, value)
  }

  function clear() {
    token.value = ''
    nickname.value = ''
    username.value = ''
    roles.value = []
    permissions.value = []
    menus.value = []
    mfaEnabled.value = false
    passwordExpired.value = false
    passwordExpiringSoon.value = false
    passwordExpireDaysLeft.value = undefined
    mustChangePassword.value = false
    localStorage.removeItem(TOKEN_KEY)
  }

  async function loadPermissionInfo() {
    const info: PermissionInfo = await getPermissionInfo()
    nickname.value = info.nickname
    username.value = info.username
    roles.value = info.roles
    permissions.value = info.permissions
    menus.value = info.menus
    mfaEnabled.value = Boolean(info.mfaEnabled)
    passwordExpired.value = Boolean(info.passwordExpired)
    passwordExpiringSoon.value = Boolean(info.passwordExpiringSoon)
    passwordExpireDaysLeft.value = info.passwordExpireDaysLeft
    mustChangePassword.value = Boolean(info.mustChangePassword)
  }

  /** 按钮级权限判断：super_admin 持有 * 通配 */
  function hasPerm(perm: string | undefined): boolean {
    if (!perm) return true
    if (permissions.value.includes('*')) return true
    return permissions.value.includes(perm)
  }

  return {
    token,
    nickname,
    username,
    roles,
    permissions,
    menus,
    mfaEnabled,
    passwordExpired,
    passwordExpiringSoon,
    passwordExpireDaysLeft,
    mustChangePassword,
    setToken,
    clear,
    loadPermissionInfo,
    hasPerm,
  }
})
