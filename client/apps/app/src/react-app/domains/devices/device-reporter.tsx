/** @jsxImportSource react */
import { useEffect, useReducer, useState } from "react"
import { useQueryClient } from "@tanstack/react-query"

import { readDenSettings } from "@/app/lib/den"
import { denSessionUpdatedEvent, denSettingsChangedEvent } from "@/app/lib/den-session-events"
import { desktopBridge } from "@/app/lib/desktop"
import { desktopRunnerId } from "@/react-app/domains/automations/automation-runner-identity"
import { useAutomationsDenContext } from "@/react-app/domains/automations/use-automations"
import { useDenAuth } from "@/react-app/domains/cloud/den-auth-provider"
import { denSignInKey, markThisComputerDisconnected, useThisComputerDisconnected } from "./computer-connection-store"
import { DEVICE_REPORT_POLL_MS, createDeviceReporter, deviceReportFailure, type DeviceReportOutcome } from "./device-report"
import { createRelayClient } from "./relay-client"
import { RELAY_SYNC_EVENT } from "./session-access-section"
import { useThisDeviceId, useThisDeviceStore } from "./this-device-store"
import { remoteDevicesQueryKey } from "./use-remote-devices"

export function DeviceReporter({ computersEnabled }: { computersEnabled: boolean }) {
  const context = useAutomationsDenContext()
  const { refresh: checkSignIn } = useDenAuth()
  const disconnected = useThisComputerDisconnected()
  const queryClient = useQueryClient()
  const storedDeviceId = useThisDeviceId(context.organizationId)
  const [effectiveRemoteMode, setEffectiveRemoteMode] = useState<string>("off")
  const [reportedDeviceId, setReportedDeviceId] = useState<string | null>(null)
  const activeDeviceId = reportedDeviceId ?? storedDeviceId ?? null
  const [, refresh] = useReducer((count: number) => count + 1, 0)
  useEffect(() => {
    window.addEventListener(denSessionUpdatedEvent, refresh)
    window.addEventListener(denSettingsChangedEvent, refresh)
    const onRelaySync = (ev: Event) => {
      const detail = (ev as CustomEvent<{ deviceId?: string; effective?: string }>).detail
      if (detail?.deviceId) setReportedDeviceId(detail.deviceId)
      if (typeof detail?.effective === "string") setEffectiveRemoteMode(detail.effective)
    }
    window.addEventListener(RELAY_SYNC_EVENT, onRelaySync)
    return () => {
      window.removeEventListener(denSessionUpdatedEvent, refresh)
      window.removeEventListener(denSettingsChangedEvent, refresh)
      window.removeEventListener(RELAY_SYNC_EVENT, onRelaySync)
    }
  }, [])

  const { client, organizationId } = context
  const active = context.ready
  useEffect(() => {
    if (!active || !client || !organizationId || disconnected) return
    const signIn = denSignInKey(readDenSettings())
    const reporter = createDeviceReporter({
      computersEnabled,
      readIdentity: () => desktopBridge.desktopDeviceIdentity(),
      readSnapshot: () => desktopBridge.computerDevices(),
      fallbackInstallId: desktopRunnerId,
      send: async (report): Promise<DeviceReportOutcome> => {
        try {
          const response = await client.reportThisComputer(organizationId, report)
          setReportedDeviceId(response.device.id)
          setEffectiveRemoteMode(response.device.remoteAccess?.effective ?? "off")
          return { kind: "sent", deviceId: response.device.id, reportAfterSeconds: response.reportAfterSeconds }
        } catch (error) {
          return deviceReportFailure(error)
        }
      },
      onDisconnected: () => {
        setEffectiveRemoteMode("off")
        markThisComputerDisconnected(signIn)
        void checkSignIn()
      },
      onSignInRefused: () => { void checkSignIn() },
      onReported: (deviceId) => {
        const known = useThisDeviceStore.getState().deviceIds[organizationId]
        useThisDeviceStore.getState().setDeviceId(organizationId, deviceId)
        if (known !== deviceId) void queryClient.invalidateQueries({ queryKey: remoteDevicesQueryKey(organizationId) })
      },
    })
    reporter.start()
    const check = () => { if (document.visibilityState === "visible") void reporter.check() }
    const timer = window.setInterval(check, DEVICE_REPORT_POLL_MS)
    window.addEventListener("focus", check)
    document.addEventListener("visibilitychange", check)
    return () => {
      reporter.stop()
      window.clearInterval(timer)
      window.removeEventListener("focus", check)
      document.removeEventListener("visibilitychange", check)
    }
  }, [active, checkSignIn, client, computersEnabled, disconnected, organizationId, queryClient])

  // 定期轻量同步本机远程访问生效状态，保证后台调整组织策略后 15 秒内自动建连/断连
  useEffect(() => {
    if (!active || !organizationId || !activeDeviceId || disconnected) return
    let cancelled = false
    const syncAccess = async () => {
      const settings = readDenSettings()
      if (!settings.authToken || !settings.apiBaseUrl) return
      try {
        const base = settings.apiBaseUrl.replace(/\/+$/, "")
        const res = await fetch(`${base}/v1/computers/${encodeURIComponent(activeDeviceId)}/access`, {
          method: "GET",
          headers: {
            Authorization: `Bearer ${settings.authToken}`,
            "x-openwork-org-id": organizationId,
          },
        })
        if (!res.ok || cancelled) return
        const data = (await res.json()) as { effective?: string; connected?: boolean }
        if (!cancelled && typeof data.effective === "string") {
          setEffectiveRemoteMode(data.effective)
        }
      } catch {
        // 忽略网络瞬断，等待下次同步
      }
    }
    void syncAccess()
    const timer = window.setInterval(() => void syncAccess(), 15_000)
    return () => {
      cancelled = true
      window.clearInterval(timer)
    }
  }, [active, activeDeviceId, disconnected, organizationId])

  // 当设备生效远程访问模式为 created / all 且未断开时，自动维持加密 WebSocket 反向中继长连接
  useEffect(() => {
    if (!active || !organizationId || !activeDeviceId || disconnected) return
    if (effectiveRemoteMode !== "created" && effectiveRemoteMode !== "all") return
    const settings = readDenSettings()
    if (!settings.authToken || !settings.apiBaseUrl) return
    const signIn = denSignInKey(settings)
    const relay = createRelayClient({
      apiBaseUrl: settings.apiBaseUrl,
      authToken: settings.authToken,
      organizationId,
      deviceId: activeDeviceId,
      localServerUrl: typeof window !== "undefined" ? window.localStorage.getItem("openwork.server.url") : null,
      onForceDisconnect: () => {
        setEffectiveRemoteMode("off")
        markThisComputerDisconnected(signIn)
        void checkSignIn()
      },
    })
    relay.start()
    return () => {
      relay.stop()
    }
  }, [active, activeDeviceId, checkSignIn, disconnected, effectiveRemoteMode, organizationId])

  return null
}
