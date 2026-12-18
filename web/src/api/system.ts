import request from './request'

/* ---------- 用户 ---------- */

export interface UserRow {
  id: string
  username: string
  nickname: string
  mobile?: string
  email?: string
  orgCode?: string
  status: number
  createTime: string
  passwordUpdateTime?: string
  mustChangePassword?: number
  mfaEnabled?: number
  locked?: boolean
  lockRemainMinutes?: number
  roleIds: string[]
}

export interface UserSave {
  id?: string
  username?: string
  nickname: string
  mobile?: string
  email?: string
  orgCode?: string
  roleIds?: string[]
}

export function getUserPage(params: { pageNo: number; pageSize: number; keyword?: string; status?: number; orgCode?: string }) {
  return request.get('/system/user/page', { params }) as Promise<{ total: number; list: UserRow[] }>
}

export function createUser(data: UserSave) {
  return request.post('/system/user/create', data) as Promise<string>
}

export function updateUser(data: UserSave) {
  return request.put('/system/user/update', data)
}

export function updateUserStatus(id: string, status: number) {
  return request.put('/system/user/status', { id, status })
}

export function resetUserPassword(id: string, password: string) {
  return request.put('/system/user/reset-password', { id, password })
}

export function unlockUser(id: string) {
  return request.put('/system/user/unlock', null, { params: { id } })
}

/* ---------- 个人中心与 MFA ---------- */

export interface ProfileInfo {
  id: string
  username: string
  nickname: string
  mobile?: string
  email?: string
  roleNames: string[]
  createTime: string
  passwordUpdateTime?: string
  passwordExpired: boolean
  passwordExpiringSoon: boolean
  passwordExpireDaysLeft: number
  mustChangePassword: boolean
  mfaEnabled: boolean
  passwordPolicyDesc: string
}

export interface MfaSetupInfo {
  secret: string
  otpAuthUri: string
  qrImageBase64: string
}

export function getProfile() {
  return request.get('/system/user/profile') as Promise<ProfileInfo>
}

export function updateProfile(data: { nickname: string; mobile?: string; email?: string }) {
  return request.put('/system/user/profile', data)
}

export function changeOwnPassword(data: { oldPassword: string; newPassword: string }) {
  return request.put('/system/user/profile/password', data)
}

export function setupOwnMfa() {
  return request.post('/system/user/profile/mfa/setup') as Promise<MfaSetupInfo>
}

export function enableOwnMfa(code: string) {
  return request.post('/system/user/profile/mfa/enable', { code })
}

export function disableOwnMfa(data: { password: string; code: string }) {
  return request.post('/system/user/profile/mfa/disable', data)
}

/* ---------- 操作审计日志 ---------- */

export interface OperLogRow {
  id: string
  userId?: string
  username?: string
  module: string
  operation: string
  method?: string
  params?: string
  beforeValue?: string
  afterValue?: string
  resultCode?: number
  ip?: string
  durationMs?: number
  createTime: string
}

export function getOperLogPage(params: {
  pageNo: number
  pageSize: number
  module?: string
  username?: string
  resultCode?: number
  keyword?: string
}) {
  return request.get('/system/oper-log/page', { params }) as Promise<{ total: number; list: OperLogRow[] }>
}

/* ---------- 角色 ---------- */

export interface RoleRow {
  id: string
  name: string
  code: string
  sort: number
  status: number
  dataScope?: string
  scopeProductTypes?: string
  scopeBookCodes?: string
  remark?: string
  createTime: string
}

/** 启用角色列表（用户管理下拉用） */
export function getRoleList() {
  return request.get('/system/role/list') as Promise<RoleRow[]>
}

export function getRolePage(params: { pageNo: number; pageSize: number; keyword?: string; status?: number }) {
  return request.get('/system/role/page', { params }) as Promise<{ total: number; list: RoleRow[] }>
}

export interface RoleSave {
  id?: string
  name: string
  code: string
  sort?: number
  status?: number
  dataScope?: string
  scopeProductTypes?: string
  scopeBookCodes?: string
  remark?: string
}

export function createRole(data: RoleSave) {
  return request.post('/system/role/create', data) as Promise<string>
}

export function updateRole(data: RoleSave) {
  return request.put('/system/role/update', data)
}

export function updateRoleStatus(id: string, status: number) {
  return request.put('/system/role/status', { id, status })
}

export function deleteRole(id: string) {
  return request.delete('/system/role/delete', { params: { id } })
}

export function getRoleMenuIds(roleId: string) {
  return request.get('/system/role/menu-ids', { params: { roleId } }) as Promise<string[]>
}

export function assignRoleMenus(roleId: string, menuIds: string[]) {
  return request.put('/system/role/assign-menus', { roleId, menuIds })
}

/* ---------- 菜单 ---------- */

export interface MenuRow {
  id: string
  name: string
  /** D-目录 M-菜单 B-按钮 */
  type: 'D' | 'M' | 'B'
  parentId: string
  permission?: string
  path?: string
  component?: string
  icon?: string
  sort: number
  status: number
  children: MenuRow[]
}

export function getMenuTree() {
  return request.get('/system/menu/tree') as Promise<MenuRow[]>
}

export interface MenuSave {
  id?: string
  name: string
  permission?: string
  type: 'D' | 'M' | 'B'
  parentId: string
  path?: string
  component?: string
  icon?: string
  sort?: number
  status?: number
}

export function saveMenu(data: MenuSave) {
  return request.post('/system/menu/save', data) as Promise<string>
}

export function deleteMenu(id: string) {
  return request.delete('/system/menu/delete', { params: { id } })
}

/* ---------- 数据字典 ---------- */

export interface DictTypeRow {
  id: string
  name: string
  code: string
  remark?: string
  status: number
  createTime: string
}

export interface DictDataRow {
  id: string
  dictTypeId: string
  label: string
  value: string
  sort: number
  remark?: string
  status: number
  createTime: string
}

export function getDictTypePage(params: { pageNo: number; pageSize: number; keyword?: string; status?: number }) {
  return request.get('/system/dict/type/page', { params }) as Promise<{ total: number; list: DictTypeRow[] }>
}

export interface DictTypeSave {
  id?: string
  name: string
  code: string
  remark?: string
  status?: number
}

export function createDictType(data: DictTypeSave) {
  return request.post('/system/dict/type/create', data) as Promise<string>
}

export function updateDictType(data: DictTypeSave) {
  return request.put('/system/dict/type/update', data)
}

export function deleteDictType(id: string) {
  return request.delete('/system/dict/type/delete', { params: { id } })
}

export function getDictDataList(dictTypeId: string) {
  return request.get('/system/dict/data/list', { params: { dictTypeId } }) as Promise<DictDataRow[]>
}

export interface DictDataSave {
  id?: string
  dictTypeId: string
  label: string
  value: string
  sort?: number
  remark?: string
  status?: number
}

export function saveDictData(data: DictDataSave) {
  return request.post('/system/dict/data/save', data) as Promise<string>
}

export function deleteDictData(id: string) {
  return request.delete('/system/dict/data/delete', { params: { id } })
}

/** 业务表单下拉取值：按编码取启用字典项（登录即可调用，无需字典权限） */
export function fetchDictOptions(code: string) {
  return request.get('/system/dict/data/by-code', { params: { code } }) as Promise<DictDataRow[]>
}

/* ---------- 交易日历 ---------- */

export interface TradeDateInfo {
  baseDate: string
  tradingDay: boolean
  applyDate: string
  confirmDate: string
  calendarInitialized: boolean
  cutOffTime?: string
  afterCutOff?: boolean
}

export interface TradeCalendarDay {
  id: string
  calDate: string
  calYear: number
  dayOfWeek: number
  isTrading: number
  isLastWeek: number
  isLastMonth: number
  isLastQuarter: number
  isLastYear: number
  source: string
  remark?: string
}

export interface TradeCalendarYearSummary {
  year: number
  totalDays: number
  tradingDays: number
  nonTradingDays: number
  lastSyncTime?: string
  lastSyncMessage?: string
  lastSyncSuccess?: number
}

export interface TradeCalendarSyncResult {
  year: number
  success: boolean
  initializedDays: number
  tradingDays: number
  message: string
}

export interface TradeCalendarSyncLog {
  id: string
  syncYear: number
  triggerType: string
  tradingDays: number
  success: number
  message?: string
  costMs?: number
  creator: string
  createTime: string
}

export function getTradeDateInfo(date?: string) {
  return request.get('/system/calendar/trade-info', { params: date ? { date } : undefined }) as Promise<TradeDateInfo>
}

export function getCalendarMonthDays(year: number, month: number) {
  return request.get('/system/calendar/month', { params: { year, month } }) as Promise<TradeCalendarDay[]>
}

export function getCalendarYearSummary(year: number) {
  return request.get('/system/calendar/year-summary', { params: { year } }) as Promise<TradeCalendarYearSummary>
}

export function getCalendarSyncLogs(year?: number, limit = 20) {
  return request.get('/system/calendar/sync-logs', { params: { year, limit } }) as Promise<TradeCalendarSyncLog[]>
}

export function initCalendarYear(year: number) {
  return request.post('/system/calendar/init-year', null, { params: { year } }) as Promise<{ year: number; inserted: number }>
}

export function syncCalendarYear(year: number, force = false) {
  return request.post('/system/calendar/sync', null, { params: { year, force } }) as Promise<TradeCalendarSyncResult>
}

export function updateCalendarDay(data: { calDate: string; isTrading: number; remark?: string }) {
  return request.put('/system/calendar/update-day', data)
}
