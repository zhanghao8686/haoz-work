/** @jsxImportSource react */
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import type { RemoteSessionAccessMode } from "@openwork/types/automations";
import { readDenSettings } from "@/app/lib/den";
import type { RemoteSessionAccessState } from "@/app/lib/desktop";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldDescription, FieldLabel, FieldTitle } from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { ConfirmModal } from "@/react-app/design-system/modals/confirm-modal";
import { useAutomationsDenContext } from "../automations/use-automations";
import { LayoutSection, LayoutSectionHeader, LayoutSectionTitle } from "../settings/settings-layout";
import { useThisDeviceId } from "./this-device-store";
import { remoteDevicesQueryKey, useRemoteDevicesQuery } from "./use-remote-devices";

export const RELAY_SYNC_EVENT = "openwork:relay-sync";

function dispatchRelaySync(deviceId: string, effective: string) {
  if (typeof window === "undefined") return;
  window.dispatchEvent(new CustomEvent(RELAY_SYNC_EVENT, { detail: { deviceId, effective } }));
}

export const sessionAccessQueryKey = ["desktop", "remote-session-access"] as const;
const SESSION_ACCESS_REFRESH_MS = 5_000;
const HEADING = "其他设备可以在这台计算机上做什么";
const NOT_CONNECTED = "此计算机连接到您的组织后即可使用。";

const CHOICES: ReadonlyArray<{ mode: RemoteSessionAccessMode; title: string; description: string }> = [
  { mode: "off", title: "不允许任何操作", description: "您的其他设备、Workbot 和智能体无法在此计算机上启动或访问任何内容。" },
  { mode: "created", title: "在此启动任务", description: "为您服务的其他设备、Workbot 和智能体可以在此启动任务，并跟进、继续和回复由它们启动的任务。" },
  { mode: "all", title: "同时可打开我在此启动的会话", description: "它们还可以打开您在此计算机上启动的会话，继续、停止这些会话，并回复其中的问题和权限请求。" },
];

export function lockedReason(mode: RemoteSessionAccessMode, state: RemoteSessionAccessState): string | null {
  if (!state.connected) return NOT_CONNECTED;
  if (mode === "off") return null;
  if (state.ceiling === "off") return "您的组织已关闭此功能。";
  if (mode === "created") return null;
  if (!state.supported) return "请重新登录或更新 OpenWork 以使用此功能。";
  if (state.ceiling === null) return NOT_CONNECTED;
  if (state.ceiling === "created") return "您的组织仅允许远程启动的任务。";
  return null;
}

function unchosenNote(state: RemoteSessionAccessState): string | null {
  if (!state.connected || state.mode !== null) return null;
  if (state.optIn) return "您尚未授权这台计算机，因此目前无法从外部访问。";
  return state.effective === "created" ? "您尚未做出选择。此前已默认允许来自您其他设备的任务。" : null;
}

function describeChoices(state: RemoteSessionAccessState) {
  let written: string | null = null;
  return CHOICES.map(choice => {
    const reason = lockedReason(choice.mode, state);
    const stored = state.mode === choice.mode;
    const note = reason === null ? null : stored ? `未生效。${reason}` : reason === written ? null : reason;
    if (note !== null) written = reason;
    return { ...choice, locked: reason !== null, note };
  });
}

export function SessionAccessSection() {
  const context = useAutomationsDenContext();
  const queryClient = useQueryClient();
  const orgId = context.organizationId;
  const storedDeviceId = useThisDeviceId(orgId);
  const devicesQuery = useRemoteDevicesQuery(context);
  const fallbackDesktop = devicesQuery.data?.find((d) => d.kind === "desktop" && d.access === "mine" && !d.disconnectedAt);
  const deviceId = storedDeviceId ?? fallbackDesktop?.id ?? null;

  if (!context.ready || !orgId || !deviceId) {
    const bridge = typeof window === "undefined" ? undefined : window.__OPENWORK_ELECTRON__?.remoteSessionAccess;
    if (!bridge?.get || !bridge.set) return null;
    return <SessionAccessChoices deviceId={null} read={bridge.get} write={bridge.set} />;
  }

  const readFromBackend = async (): Promise<RemoteSessionAccessState> => {
    const settings = readDenSettings();
    const base = (settings.apiBaseUrl ?? settings.baseUrl).replace(/\/+$/, "");
    const res = await fetch(`${base}/v1/computers/${encodeURIComponent(deviceId)}/access`, {
      method: "GET",
      headers: {
        Authorization: `Bearer ${settings.authToken ?? ""}`,
        "x-openwork-org-id": orgId,
      },
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const data = (await res.json()) as RemoteSessionAccessState;
    dispatchRelaySync(deviceId, data.effective);
    return data;
  };

  const writeToBackend = async (mode: RemoteSessionAccessMode): Promise<RemoteSessionAccessState> => {
    const settings = readDenSettings();
    const base = (settings.apiBaseUrl ?? settings.baseUrl).replace(/\/+$/, "");
    const res = await fetch(`${base}/v1/computers/${encodeURIComponent(deviceId)}/access`, {
      method: "PUT",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${settings.authToken ?? ""}`,
        "x-openwork-org-id": orgId,
      },
      body: JSON.stringify({ mode }),
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const payload = (await res.json()) as { accessState?: RemoteSessionAccessState };
    const nextState = payload.accessState ?? (await readFromBackend());
    dispatchRelaySync(deviceId, nextState.effective);
    void queryClient.invalidateQueries({ queryKey: remoteDevicesQueryKey(orgId) });
    return nextState;
  };

  return <SessionAccessChoices deviceId={deviceId} read={readFromBackend} write={writeToBackend} />;
}

function SessionAccessChoices({ deviceId, read, write }: {
  deviceId: string | null;
  read: () => Promise<RemoteSessionAccessState>;
  write: (mode: RemoteSessionAccessMode) => Promise<RemoteSessionAccessState>;
}) {
  const query = useQuery({
    queryKey: [...sessionAccessQueryKey, deviceId ?? "local"],
    queryFn: () => read(),
    refetchInterval: SESSION_ACCESS_REFRESH_MS,
    retry: false,
  });
  const [confirming, setConfirming] = useState(false);
  const [saving, setSaving] = useState(false);
  const [failed, setFailed] = useState(false);
  const state = query.data;
  const shown = state?.connected ? state.mode ?? state.effective : null;
  const note = state ? unchosenNote(state) : null;
  async function choose(mode: RemoteSessionAccessMode) {
    setConfirming(false);
    setFailed(false);
    setSaving(true);
    try {
      await write(mode);
    } catch {
      setFailed(true);
    }
    await query.refetch();
    setSaving(false);
  }
  return <LayoutSection>
    <LayoutSectionHeader><LayoutSectionTitle>{HEADING}</LayoutSectionTitle></LayoutSectionHeader>
    {query.isPending ? <div aria-label="正在检查此计算机的设置" className="h-12 animate-pulse rounded bg-muted motion-reduce:animate-none" /> : null}
    {query.isError && !state ? <div role="alert" className="flex flex-wrap items-center gap-3 text-sm"><span>无法读取此计算机的设置。</span><Button size="sm" variant="outline" onClick={() => void query.refetch()}>重试</Button></div> : null}
    {state ? <RadioGroup aria-label={HEADING} value={shown ?? ""} onValueChange={next => { if (next === "all") setConfirming(true); else if (next === "off" || next === "created") void choose(next); }}>
      {describeChoices(state).map(choice => <FieldLabel key={choice.mode} htmlFor={`session-access-${choice.mode}`}><Field orientation="horizontal">
        <RadioGroupItem
          id={`session-access-${choice.mode}`}
          value={choice.mode}
          disabled={saving || choice.locked}
          onClick={() => { if (state.mode === null && shown === choice.mode) void choose(choice.mode); }}
        />
        <FieldContent>
          <FieldTitle>{choice.title}</FieldTitle>
          <FieldDescription>{choice.description}</FieldDescription>
          {choice.note ? <FieldDescription data-testid={`session-access-reason-${choice.mode}`}>{choice.note}</FieldDescription> : null}
        </FieldContent>
      </Field></FieldLabel>)}
    </RadioGroup> : null}
    {note ? <p role="status" data-testid="session-access-unchosen" className="text-sm text-muted-foreground">{note}</p> : null}
    {failed ? <p role="alert" className="text-sm text-destructive">无法更改此设置，请重试。</p> : null}
    <ConfirmModal
      open={confirming}
      title="允许其他设备访问所有会话吗？"
      message="为您服务的其他设备、Workbot 和智能体将能够打开此计算机上的任何会话，继续或停止任务，并回复其中的问题和权限请求。您可以随时在此关闭该选项。"
      confirmLabel="允许所有会话"
      cancelLabel="取消"
      onConfirm={() => void choose("all")}
      onCancel={() => setConfirming(false)}
    />
  </LayoutSection>;
}
