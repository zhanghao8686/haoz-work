import assert from "node:assert/strict"
import test from "node:test"

import { buildRelayWebSocketUrl, createRelayClient } from "../src/react-app/domains/devices/relay-client.ts"

class FakeWebSocket {
  static instances: FakeWebSocket[] = []
  readonly url: string
  readyState = 0
  sent: Array<Record<string, unknown>> = []
  closed = false
  onopen: (() => void) | null = null
  onmessage: ((ev: { data: string }) => void) | null = null
  onclose: (() => void) | null = null
  onerror: (() => void) | null = null

  constructor(url: string) {
    this.url = url
    FakeWebSocket.instances.push(this)
  }

  triggerOpen() {
    this.readyState = 1
    this.onopen?.()
  }

  triggerMessage(frame: Record<string, unknown>) {
    this.onmessage?.({ data: JSON.stringify(frame) })
  }

  send(raw: string) {
    this.sent.push(JSON.parse(raw) as Record<string, unknown>)
  }

  close() {
    this.readyState = 3
    this.closed = true
    this.onclose?.()
  }
}

test("buildRelayWebSocketUrl converts http/https to ws/wss with query params", () => {
  const wsUrl = buildRelayWebSocketUrl("http://localhost:1024/", "dev_1", "org_1", "tok_abc")
  assert.equal(wsUrl, "ws://localhost:1024/v1/relay/ws?deviceId=dev_1&organizationId=org_1&token=tok_abc")

  const wssUrl = buildRelayWebSocketUrl("https://den.example.com", "dev_2", "org_2", "tok_xyz")
  assert.equal(wssUrl, "wss://den.example.com/v1/relay/ws?deviceId=dev_2&organizationId=org_2&token=tok_xyz")
})

test("createRelayClient responds to ping, probe, http_request streaming and stops on force_disconnect", async () => {
  FakeWebSocket.instances = []
  let forceDisconnectReason = ""

  const fakeFetch: typeof fetch = async (input) => {
    const url = String(input)
    if (url.endsWith("/health")) {
      return new Response("ok", { status: 200 })
    }
    const encoder = new TextEncoder()
    const stream = new ReadableStream({
      start(controller) {
        controller.enqueue(encoder.encode("chunk-A"))
        controller.enqueue(encoder.encode("chunk-B"))
        controller.close()
      },
    })
    return new Response(stream, { status: 200 })
  }

  const handle = createRelayClient({
    apiBaseUrl: "http://localhost:1024",
    authToken: "tok_test",
    organizationId: "org_1",
    deviceId: "dev_1",
    localServerUrl: "http://127.0.0.1:4096",
    WebSocketImpl: FakeWebSocket as unknown as typeof WebSocket,
    fetchImpl: fakeFetch,
    heartbeatIntervalMs: 60_000,
    onForceDisconnect: (reason) => {
      forceDisconnectReason = reason
    },
  })

  handle.start()
  assert.equal(FakeWebSocket.instances.length, 1)
  const ws = FakeWebSocket.instances[0]
  ws.triggerOpen()

  // 1. ping -> pong
  ws.triggerMessage({ type: "ping", ts: 42 })
  assert.deepEqual(ws.sent.at(-1), { type: "pong", ts: 42 })

  // 2. probe -> probe_ack
  ws.triggerMessage({ type: "probe", requestId: "rprb_1" })
  await new Promise((r) => setTimeout(r, 20))
  const probeAck = ws.sent.find((f) => f.type === "probe_ack")
  assert.ok(probeAck)
  assert.equal(probeAck.requestId, "rprb_1")
  assert.equal(probeAck.localServerOk, true)

  // 3. http_request -> http_chunk * 2 + http_end
  ws.triggerMessage({ type: "http_request", requestId: "rreq_1", method: "POST", path: "/session/1", body: "{}" })
  await new Promise((r) => setTimeout(r, 30))
  const chunks = ws.sent.filter((f) => f.type === "http_chunk" && f.requestId === "rreq_1")
  assert.equal(chunks.length, 2)
  assert.equal(chunks[0].chunk, "chunk-A")
  assert.equal(chunks[1].chunk, "chunk-B")
  const endFrame = ws.sent.find((f) => f.type === "http_end" && f.requestId === "rreq_1")
  assert.ok(endFrame)

  // 4. 非法路径穿越必须被拦截返回 http_error
  ws.triggerMessage({ type: "http_request", requestId: "rreq_bad", method: "GET", path: "/../etc/passwd" })
  await new Promise((r) => setTimeout(r, 10))
  const errFrame = ws.sent.find((f) => f.type === "http_error" && f.requestId === "rreq_bad")
  assert.ok(errFrame)
  assert.equal(errFrame.status, 400)

  // 5. force_disconnect 触发回调并永久停止重连
  ws.triggerMessage({ type: "force_disconnect", reason: "admin_revoked" })
  assert.equal(forceDisconnectReason, "admin_revoked")
  assert.equal(ws.closed, true)
  handle.stop()
})
