import request from './request'

export interface MenuTreeNode {
  id: string
  name: string
  type: 'D' | 'M' | 'B'
  parentId: string
  permission?: string
  path?: string
  component?: string
  icon?: string
  sort: number
  children: MenuTreeNode[]
}

export interface PermissionInfo {
  userId: string
  username: string
  nickname: string
  roles: string[]
  permissions: string[]
  menus: MenuTreeNode[]
  mfaEnabled?: boolean
  passwordExpired?: boolean
  passwordExpiringSoon?: boolean
  passwordExpireDaysLeft?: number
  mustChangePassword?: boolean
}

export interface CaptchaResp {
  captchaId: string
  imageBase64: string
  captchaRequired: boolean
  defaultCode?: string | null
}

export interface LoginResp {
  userId: string
  tokenName?: string
  tokenValue?: string
  mfaRequired?: boolean
  mfaTicket?: string
  passwordExpired?: boolean
  passwordExpiringSoon?: boolean
  passwordExpireDaysLeft?: number
  mustChangePassword?: boolean
}

export function getCaptcha(username?: string) {
  return request.get('/auth/captcha', { params: username ? { username } : undefined }) as Promise<CaptchaResp>
}

export function login(data: {
  username: string
  password: string
  captchaId?: string
  captchaCode?: string
  mfaCode?: string
}) {
  return request.post('/auth/login', data) as Promise<LoginResp>
}

export function verifyMfa(data: { mfaTicket: string; mfaCode: string }) {
  return request.post('/auth/mfa/verify', data) as Promise<LoginResp>
}

export function logout() {
  return request.post('/auth/logout')
}

export function getPermissionInfo() {
  return request.get('/auth/permission-info') as Promise<PermissionInfo>
}
