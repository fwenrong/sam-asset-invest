import request from './request'

/* ---------- 银行联行号（开户行模糊下拉） ---------- */

export interface BankHead {
  bankNo: string
  bankName: string
  bankCode: string
}

export interface BankBranchOpt {
  bankNo: string
  bankName: string
}

/** 总行/法人机构模糊查询（开户行一级下拉，仅需登录态） */
export function getBankHeads(keyword: string) {
  return request.get('/system/bank/head-list', { params: { keyword } }) as Promise<BankHead[]>
}

/** 分支/网点模糊查询（二级下拉，可跳过只选总行） */
export function getBankBranches(headBankNo: string, keyword: string) {
  return request.get('/system/bank/branch-list', { params: { headBankNo, keyword } }) as Promise<BankBranchOpt[]>
}
