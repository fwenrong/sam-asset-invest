import request from './request'

export interface DataScopeInfo {
  userId?: string
  username?: string
  orgCode: string
  dataScope: 'ALL' | 'ORG' | 'SELF'
  allowedProductTypes?: number[] | null
}

export interface ApprovalPolicyRow {
  id: string
  actionType: string
  actionName: string
  dualControl: number
  strictDirectBlock: number
  amountThreshold: string | number
  remark?: string
}

export interface ApprovalRequestRow {
  id: string
  requestNo: string
  actionType: string
  bizKey: string
  bizTitle: string
  orgCode: string
  productType?: number
  amountFen: string | number
  reason: string
  payloadJson: string
  beforeValue?: string
  afterValue?: string
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | 'FAILED'
  makerUserId: string
  makerUsername: string
  checkerUserId?: string
  checkerUsername?: string
  checkerComment?: string
  checkedTime?: string
  execResult?: string
  createTime: string
}

export function getMyDataScope() {
  return request.get('/system/approval/my-scope') as Promise<DataScopeInfo>
}

export function getApprovalPage(params: {
  pageNo: number
  pageSize: number
  actionType?: string
  status?: string
  keyword?: string
  orgCode?: string
}) {
  return request.get('/system/approval/page', { params }) as Promise<{ total: number; list: ApprovalRequestRow[] }>
}

export function getApprovalPendingCount() {
  return request.get('/system/approval/pending-count') as Promise<number>
}

export function submitApproval(data: { actionType: string; payloadJson: string; reason: string }) {
  return request.post('/system/approval/submit', data) as Promise<ApprovalRequestRow>
}

export function approveRequest(data: { id: string; comment?: string }) {
  return request.post('/system/approval/approve', data) as Promise<ApprovalRequestRow>
}

export function rejectRequest(data: { id: string; comment?: string }) {
  return request.post('/system/approval/reject', data) as Promise<ApprovalRequestRow>
}

export function cancelApprovalRequest(data: { id: string; comment?: string }) {
  return request.post('/system/approval/cancel', data) as Promise<ApprovalRequestRow>
}

export function listApprovalPolicies() {
  return request.get('/system/approval/policy/list') as Promise<ApprovalPolicyRow[]>
}

export function updateApprovalPolicy(data: {
  id: string
  dualControl: number
  strictDirectBlock: number
  amountThreshold: number
  remark?: string
}) {
  return request.put('/system/approval/policy/update', data)
}
