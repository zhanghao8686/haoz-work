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
  const [reported, setReported] = useState<{ org: string; id: string }>()
  const activeDeviceId = reported?.org === context.organizationId ? reported.id : storedDeviceId
  const [, refresh] = useReducer((count: number) => count + 1, 0)
  const { client, organizationId } = context
  const active = context.ready
  useEffect(() => {
    window.addEventListener(denSessionUpdatedEvent, refresh)
    window.addEventListener(denSettingsChangedEvent, refresh)
    const onRelaySync = (ev: Event) => {
      const detail = (ev as CustomEvent<{ deviceId?: string; effective?: string }>).detail
      if (organizationId && detail?.deviceId) setReported({ org: organizationId, id: detail.deviceId })
      if (typeof detail?.effective === "string") setEffectiveRemoteMode(detail.effective)
    }
    window.addEventListener(RELAY_SYNC_EVENT, onRelaySync)
    const unsubscribe = () => {
      window.removeEventListener(denSessionUpdatedEvent, refresh)
      window.removeEventListener(denSettingsChangedEvent, refresh)
      window.removeEventListener(RELAY_SYNC_EVENT, onRelaySync)
    }
    if (!active || !client || !organizationId || disconnected) return unsubscribe
    let disposed = false
    const signIn = denSignInKey(readDenSettings())
    const reporter = createDeviceReporter({
      computersEnabled,
      readIdentity: () => desktopBridge.desktopDeviceIdentity(),
      readSnapshot: () => desktopBridge.computerDevices(),
      fallbackInstallId: desktopRunnerId,
      send: async (report): Promise<DeviceReportOutcome> => {
        try {
          const response = await client.reportThisComputer(organizationId, report)
          if (disposed) return { kind: "sent", deviceId: response.device.id, reportAfterSeconds: response.reportAfterSeconds }
          setReported({ org: organizationId, id: response.device.id })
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
      disposed = true
      unsubscribe()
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
    let relay: ReturnType<typeof createRelayClient> | undefined
    /** 同一个设备订阅管理策略探测和中继，避免每次心跳重建连接。 */
    function configure(mode: string) {
      if (cancelled || !activeDeviceId || !organizationId) return
      if (mode !== "created" && mode !== "all") {
        relay?.stop()
        relay = undefined
        return
      }
      if (relay) return
      const settings = readDenSettings()
      if (!settings.authToken || !settings.apiBaseUrl || settings.activeOrgId !== organizationId) return
      const signIn = denSignInKey(settings)
      relay = createRelayClient({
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
    }
    if (reported?.org === organizationId && reported.id === activeDeviceId) configure(effectiveRemoteMode)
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
          configure(data.effective)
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
      relay?.stop()
      window.clearInterval(timer)
    }
  }, [active, activeDeviceId, checkSignIn, client, disconnected, effectiveRemoteMode, organizationId, reported?.org, reported?.id])

  return null
}
