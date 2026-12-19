import request from './request'
import { useUserStore } from '@/stores/user'

export interface RealtimeEventRow {
  id: string | number
  eventNo: string
  topic: string
  eventType: string
  severity: 'INFO' | 'WARN' | 'CRITICAL' | string
  bizNo?: string
  orgCode: string
  title: string
  detail?: string
  targetPath?: string
  payloadJson?: string
  createTime: string
}

export function pullRealtimeEvents(afterId = 0, topics?: string, limit = 50) {
  return request.get('/realtime/pull', { params: { afterId, topics, limit } }) as Promise<{
    cursorId: number
    events: RealtimeEventRow[]
  }>
}

export function getRecentRealtimeEvents(topics?: string, limit = 30) {
  return request.get('/realtime/recent', { params: { topics, limit } }) as Promise<{
    cursorId: number
    events: RealtimeEventRow[]
  }>
}

export interface SseSubscription {
  close: () => void
}

/**
 * 基于 fetch + ReadableStream 建立带 Authorization 请求头的 SSE 长连接，
 * 支持断线重连与 Last-Event-ID / afterId 游标补拉。
 */
export function subscribeRealtimeSse(options: {
  afterId?: number
  topics?: string
  onConnected?: (cursorId: number) => void
  onEvent: (event: RealtimeEventRow) => void
  onStatusChange?: (connected: boolean) => void
}): SseSubscription {
  let closed = false
  let currentCursor = options.afterId
  let controller: AbortController | null = null
  let reconnectTimer: number | undefined

  async function connect() {
    if (closed) return
    const userStore = useUserStore()
    if (!userStore.token) return

    controller = new AbortController()
    const params = new URLSearchParams()
    if (currentCursor !== undefined && currentCursor >= 0) {
      params.set('afterId', String(currentCursor))
    }
    if (options.topics) {
      params.set('topics', options.topics)
    }
    const qs = params.toString()
    const url = `/api/realtime/stream${qs ? `?${qs}` : ''}`

    try {
      const resp = await fetch(url, {
        method: 'GET',
        headers: {
          Accept: 'text/event-stream',
          Authorization: `Bearer ${userStore.token}`,
          ...(currentCursor !== undefined ? { 'Last-Event-ID': String(currentCursor) } : {}),
        },
        signal: controller.signal,
      })
      const contentType = resp.headers.get('content-type') || ''
      if (resp.status === 401 || resp.status === 403) {
        closed = true
        return
      }
      if (!resp.ok || !resp.body) {
        throw new Error(`SSE HTTP ${resp.status}`)
      }
      if (!contentType.includes('text/event-stream')) {
        const text = await resp.text().catch(() => '')
        try {
          const parsed = JSON.parse(text)
          if (parsed && (parsed.code === 401 || parsed.code === 403)) {
            closed = true
            return
          }
        } catch {
          // 非 JSON 异常响应，按普通断线重连处理
        }
        throw new Error(`SSE unexpected content-type: ${contentType}`)
      }
      options.onStatusChange?.(true)

      const reader = resp.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''

      while (!closed) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        let idx: number
        while ((idx = buffer.indexOf('\n\n')) >= 0) {
          const block = buffer.slice(0, idx)
          buffer = buffer.slice(idx + 2)
          dispatchSseBlock(block)
        }
      }
    } catch {
      // 网络中断或超时，触发重连游标补拉
    } finally {
      options.onStatusChange?.(false)
      if (!closed) {
        reconnectTimer = window.setTimeout(connect, 3000)
      }
    }
  }

  function dispatchSseBlock(block: string) {
    let eventName = 'message'
    let eventId: string | undefined
    const dataLines: string[] = []
    for (const rawLine of block.split(/\r?\n/)) {
      if (!rawLine || rawLine.startsWith(':')) continue
      if (rawLine.startsWith('event:')) {
        eventName = rawLine.slice(6).trim()
      } else if (rawLine.startsWith('id:')) {
        eventId = rawLine.slice(3).trim()
      } else if (rawLine.startsWith('data:')) {
        dataLines.push(rawLine.slice(5).trimStart())
      }
    }
    if (eventId && /^\d+$/.test(eventId)) {
      currentCursor = Number(eventId)
    }
    const payload = dataLines.join('\n')
    if (!payload || eventName === 'ping') return
    try {
      const parsed = JSON.parse(payload)
      if (eventName === 'connected') {
        if (typeof parsed.cursorId === 'number') {
          currentCursor = parsed.cursorId
        }
        options.onConnected?.(currentCursor ?? 0)
        return
      }
      if (parsed && parsed.id) {
        currentCursor = Number(parsed.id)
      }
      options.onEvent(parsed as RealtimeEventRow)
    } catch {
      // 忽略非 JSON 心跳帧
    }
  }

  connect()

  return {
    close() {
      closed = true
      if (reconnectTimer !== undefined) {
        window.clearTimeout(reconnectTimer)
      }
      controller?.abort()
    },
  }
}
