/**
 * 返回浏览器本地时区的当日日期串（YYYY-MM-DD），避免 toISOString() 在东八区凌晨发生 UTC 跨日倒退。
 */
export function localToday(): string {
  const d = new Date()
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}
