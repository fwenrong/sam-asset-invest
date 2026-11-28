import axios from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import router from '@/router'

/**
 * 统一请求实例：/api 前缀经 Vite 代理转发到 48080。
 * 响应统一为 CommonResult：code=0 成功；401 跳登录；其余 ElMessage 报错。
 */
const request = axios.create({
  baseURL: '/api',
  timeout: 15000,
})

request.interceptors.request.use((config) => {
  const userStore = useUserStore()
  if (userStore.token) {
    config.headers.Authorization = `Bearer ${userStore.token}`
  }
  return config
})

request.interceptors.response.use(
  (response) => {
    const res = response.data
    if (res && typeof res.code === 'number') {
      if (res.code === 0) {
        return res.data
      }
      if (res.code === 401) {
        const userStore = useUserStore()
        userStore.clear()
        router.push('/login')
        ElMessage.warning('登录已过期，请重新登录')
        return Promise.reject(new Error(res.msg))
      }
      ElMessage.error(res.msg || '请求失败')
      return Promise.reject(new Error(res.msg || '请求失败'))
    }
    return res
  },
  (error) => {
    ElMessage.error(error.message || '网络异常')
    return Promise.reject(error)
  },
)

export default request
