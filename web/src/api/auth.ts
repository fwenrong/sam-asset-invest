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
}

export function login(data: { username: string; password: string }) {
  return request.post('/auth/login', data) as Promise<{
    userId: string
    tokenName: string
    tokenValue: string
  }>
}

export function logout() {
  return request.post('/auth/logout')
}

export function getPermissionInfo() {
  return request.get('/auth/permission-info') as Promise<PermissionInfo>
}
