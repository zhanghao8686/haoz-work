/**
 * 桌面端 WebSocket 反向中继客户端（Phase 2 · T5.1）。
 * 当员工登录企业云端且设备生效远程访问模式为 created / all 时，
 * 自动建立到后端 /v1/relay/ws 的加密长连接，支持：
 * - 30 秒周期 ping/pong 保活
 * - 1s -> 30s 指数退避自动重连
 * - 管理员 Ping 连通性探测（probe -> probe_ack）
 * - 云端 http_request 本地反向代理与分片流式回传（http_chunk / http_end / http_error）
 * - 收到 force_disconnect 时永久停止重连并触发本地下线回调
 */

export interface RelayClientOptions {
  apiBaseUrl: string
  authToken: string
  organizationId: string
  deviceId: string
  /** 本机 openwork-server 地址（为空时仅响应探测，不转发本地 HTTP） */
  localServerUrl?: string | null
  /** 收到管理员强退帧时的回调 */
  onForceDisconnect?: (reason: string) => void
  /** 连接状态变更回调（供调试或 UI 感知） */
  onStatusChange?: (status: "connecting" | "connected" | "disconnected" | "stopped") => void
  /** 可选注入 WebSocket 构造函数（便于单元测试） */
  WebSocketImpl?: typeof WebSocket
  /** 可选注入 fetch 实现（便于单元测试） */
  fetchImpl?: typeof fetch
  /** 初始重连间隔（毫秒，默认 1000） */
  initialBackoffMs?: number
  /** 最大重连间隔（毫秒，默认 30000） */
  maxBackoffMs?: number
  /** 心跳周期（毫秒，默认 30000） */
  heartbeatIntervalMs?: number
}

export interface RelayClientHandle {
  start: () => void
  stop: () => void
}

/**
 * 将后端 HTTP(S) 基址转换为 WebSocket 中继地址。
 */
export function buildRelayWebSocketUrl(
  apiBaseUrl: string,
  deviceId: string,
  organizationId: string,
  authToken: string,
): string {
  const trimmed = apiBaseUrl.trim().replace(/\/+$/, "")
  const wsBase = trimmed.startsWith("https://")
    ? "wss://" + trimmed.slice("https://".length)
    : trimmed.startsWith("http://")
      ? "ws://" + trimmed.slice("http://".length)
      : trimmed
  const params = new URLSearchParams({
    deviceId,
    organizationId,
    token: authToken,
  })
  return `${wsBase}/v1/relay/ws?${params.toString()}`
}

/**
 * 校验中继请求路径安全性，防止 SSRF 或路径穿越。
 */
function isSafeLocalPath(path: string): boolean {
  if (!path.startsWith("/")) return false
  if (path.startsWith("//") || path.includes("..")) return false
  return true
}

/**
 * 创建并管理单设备的 WebSocket 反向中继客户端。
 */
export function createRelayClient(options: RelayClientOptions): RelayClientHandle {
  const WsCtor = options.WebSocketImpl ?? (typeof WebSocket !== "undefined" ? WebSocket : undefined)
  const fetchFn = options.fetchImpl ?? (typeof fetch !== "undefined" ? fetch.bind(globalThis) : undefined)
  const initialBackoffMs = options.initialBackoffMs ?? 1000
  const maxBackoffMs = options.maxBackoffMs ?? 30_000
  const heartbeatIntervalMs = options.heartbeatIntervalMs ?? 30_000

  let socket: WebSocket | null = null
  let stopped = false
  let backoffMs = initialBackoffMs
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let heartbeatTimer: ReturnType<typeof setInterval> | null = null

  const clearTimers = () => {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (heartbeatTimer !== null) {
      clearInterval(heartbeatTimer)
      heartbeatTimer = null
    }
  }

  const sendFrame = (frame: Record<string, unknown>) => {
    if (!socket || socket.readyState !== 1) return
    try {
      socket.send(JSON.stringify(frame))
    } catch {
      // 发送失败交由 onclose 重连处理
    }
  }

  const handleProbe = async (requestId: string) => {
    const localBase = options.localServerUrl?.trim().replace(/\/+$/, "")
    if (!localBase || !fetchFn) {
      sendFrame({
        type: "probe_ack",
        requestId,
        localServerOk: true,
        detail: "桌面客户端在线（未配置独立本地服务地址）",
        ts: Date.now(),
      })
      return
    }
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), 1500)
    try {
      const resp = await fetchFn(`${localBase}/health`, { method: "GET", signal: controller.signal })
      sendFrame({
        type: "probe_ack",
        requestId,
        localServerOk: resp.ok,
        detail: `本地服务 ${localBase} HTTP ${resp.status}`,
        ts: Date.now(),
      })
    } catch (err) {
      sendFrame({
        type: "probe_ack",
        requestId,
        localServerOk: false,
        detail: `本地服务不可达：${err instanceof Error ? err.message : String(err)}`,
        ts: Date.now(),
      })
    } finally {
      clearTimeout(timer)
    }
  }

  const handleHttpRequest = async (frame: Record<string, unknown>) => {
    const requestId = String(frame.requestId ?? "")
    const method = String(frame.method ?? "GET").toUpperCase()
    const path = String(frame.path ?? "/")
    if (!requestId) return

    if (!isSafeLocalPath(path)) {
      sendFrame({ type: "http_error", requestId, status: 400, error: "非法的本地请求路径" })
      return
    }

    const localBase = options.localServerUrl?.trim().replace(/\/+$/, "")
    if (!localBase || !fetchFn) {
      sendFrame({ type: "http_error", requestId, status: 503, error: "本机未运行 openwork-server 服务" })
      return
    }

    try {
      const rawHeaders = (frame.headers && typeof frame.headers === "object"
        ? frame.headers
        : {}) as Record<string, string>
      const reqHeaders: Record<string, string> = {}
      for (const [k, v] of Object.entries(rawHeaders)) {
        if (typeof v === "string") reqHeaders[k] = v
      }
      const hasBody = method !== "GET" && method !== "HEAD" && frame.body !== undefined && frame.body !== null
      const resp = await fetchFn(`${localBase}${path}`, {
        method,
        headers: reqHeaders,
        body: hasBody ? String(frame.body) : undefined,
      })

      if (resp.body && typeof resp.body.getReader === "function") {
        const reader = resp.body.getReader()
        const decoder = new TextDecoder()
        while (true) {
          const { done, value } = await reader.read()
          if (done) break
          const chunk = decoder.decode(value, { stream: true })
          if (chunk) {
            sendFrame({ type: "http_chunk", requestId, status: resp.status, chunk })
          }
        }
        const tail = decoder.decode()
        if (tail) {
          sendFrame({ type: "http_chunk", requestId, status: resp.status, chunk: tail })
        }
      } else {
        const text = await resp.text()
        if (text) {
          sendFrame({ type: "http_chunk", requestId, status: resp.status, chunk: text })
        }
      }
      sendFrame({ type: "http_end", requestId, status: resp.status })
    } catch (err) {
      sendFrame({
        type: "http_error",
        requestId,
        status: 502,
        error: err instanceof Error ? err.message : String(err),
      })
    }
  }

  const scheduleReconnect = () => {
    if (stopped) return
    const delay = backoffMs
    backoffMs = Math.min(maxBackoffMs, backoffMs * 2)
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      connect()
    }, delay)
  }

  const connect = () => {
    if (stopped || !WsCtor) return
    clearTimers()
    options.onStatusChange?.("connecting")
    const wsUrl = buildRelayWebSocketUrl(
      options.apiBaseUrl,
      options.deviceId,
      options.organizationId,
      options.authToken,
    )

    let ws: WebSocket
    try {
      ws = new WsCtor(wsUrl)
    } catch {
      options.onStatusChange?.("disconnected")
      scheduleReconnect()
      return
    }
    socket = ws

    ws.onopen = () => {
      if (stopped || socket !== ws) {
        ws.close()
        return
      }
      backoffMs = initialBackoffMs
      options.onStatusChange?.("connected")
      heartbeatTimer = setInterval(() => {
        sendFrame({ type: "ping", ts: Date.now() })
      }, heartbeatIntervalMs)
    }

    ws.onmessage = (event) => {
      if (stopped || socket !== ws) return
      let frame: Record<string, unknown>
      try {
        frame = JSON.parse(String(event.data ?? "{}")) as Record<string, unknown>
      } catch {
        return
      }
      const type = String(frame.type ?? "")
      if (type === "ping") {
        sendFrame({ type: "pong", ts: frame.ts ?? Date.now() })
      } else if (type === "probe") {
        void handleProbe(String(frame.requestId ?? ""))
      } else if (type === "http_request") {
        void handleHttpRequest(frame)
      } else if (type === "force_disconnect") {
        stopped = true
        clearTimers()
        options.onStatusChange?.("stopped")
        try {
          ws.close(1000, "force_disconnect")
        } catch {
          // ignore
        }
        options.onForceDisconnect?.(String(frame.reason ?? "admin_revoked"))
      }
    }

    ws.onclose = () => {
      if (socket === ws) {
        socket = null
      }
      clearTimers()
      if (!stopped) {
        options.onStatusChange?.("disconnected")
        scheduleReconnect()
      }
    }

    ws.onerror = () => {
      // onclose 会紧接着触发重连
    }
  }

  return {
    start() {
      if (stopped) return
      connect()
    },
    stop() {
      stopped = true
      clearTimers()
      if (socket) {
        try {
          socket.close(1000, "client_stopped")
        } catch {
          // ignore
        }
        socket = null
      }
      options.onStatusChange?.("stopped")
    },
  }
}
