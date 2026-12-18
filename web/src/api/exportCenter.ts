import axios from 'axios'
import { ElMessage } from 'element-plus'
import request from './request'
import { useUserStore } from '@/stores/user'
import router from '@/router'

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
  let resp
  try {
    resp = await axios.get(`/api${endpoint}`, {
      params,
      responseType: 'blob',
      headers: userStore.token ? { Authorization: `Bearer ${userStore.token}` } : {},
    })
  } catch (err: any) {
    ElMessage.error(err?.message || '导出请求失败')
    throw err
  }

  const contentType = String(resp.headers['content-type'] || resp.data?.type || '').toLowerCase()
  if (contentType.includes('application/json') && resp.data instanceof Blob) {
    const text = await resp.data.text()
    try {
      const parsed = JSON.parse(text)
      if (parsed && typeof parsed.code === 'number' && parsed.code !== 0) {
        if (parsed.code === 401) {
          userStore.clear()
          router.push('/login')
          ElMessage.warning('登录已过期，请重新登录')
        } else {
          ElMessage.error(parsed.msg || '导出失败')
        }
        throw new Error(parsed.msg || '导出失败')
      }
    } catch (e: any) {
      if (e instanceof Error && e.message && e.message !== 'Unexpected end of JSON input') {
        throw e
      }
    }
  }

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
