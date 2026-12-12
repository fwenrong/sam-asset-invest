import axios from 'axios'
import request from './request'
import { useUserStore } from '@/stores/user'

export interface ExportRecordRow {
  id: string
  exportNo: string
  exportType: string
  fileName: string
  format: string
  paramsJson?: string
  rowCount: number
  fileSha256: string
  orgCode: string
  operator: string
  createTime: string
}

export function getExportHistory(params: { exportType?: string; pageNo: number; pageSize: number }) {
  return request.get('/export/history', { params }) as Promise<{ total: number; list: ExportRecordRow[] }>
}

export async function downloadExportFile(endpoint: string, params?: Record<string, any>) {
  const userStore = useUserStore()
  const resp = await axios.get(`/api${endpoint}`, {
    params,
    responseType: 'blob',
    headers: userStore.token ? { Authorization: `Bearer ${userStore.token}` } : {},
  })
  const exportNo = resp.headers['x-sam-export-no'] || ''
  const sha256 = resp.headers['x-sam-sha256'] || ''
  const rowCount = Number(resp.headers['x-sam-row-count'] || 0)

  const cd = resp.headers['content-disposition'] || ''
  let fileName = 'sam_export.csv'
  const m = /filename\*=UTF-8''([^;]+)/i.exec(cd)
  if (m && m[1]) {
    fileName = decodeURIComponent(m[1])
  }

  const blobUrl = URL.createObjectURL(resp.data)
  const link = document.createElement('a')
  link.href = blobUrl
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(blobUrl)
  return { fileName, exportNo, sha256, rowCount }
}
