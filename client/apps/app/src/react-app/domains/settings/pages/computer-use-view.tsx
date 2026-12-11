/** @jsxImportSource react */
import { useEffect, useEffectEvent, useRef, useState, useSyncExternalStore, type ComponentProps, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { CircleCheck, CircleDashed, LoaderCircle, Lock, Monitor, MonitorCheck, MonitorCog, MonitorOff, MonitorX, type LucideIcon } from "lucide-react";
import type { ComputerPermission, ComputerStatus, DesktopCommandResult, PrivateValueSettings, PrivateValueSwitch } from "@openwork/types/desktop-ipc";
import { denSessionUpdatedEvent, denSettingsChangedEvent } from "@/app/lib/den-session-events";
import { readGatewayUsageScope, subscribeGatewayUsageScope } from "@/app/lib/gateway-usage-scope";

import { desktopBridge } from "@/app/lib/desktop";
import type { FileSendGrants, OpenworkServerClient } from "@/app/lib/openwork-server";
import { isElectronRuntime, isMacPlatform } from "@/app/utils";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { cn } from "@/lib/utils";
import {
  LayoutSection,
  LayoutSectionItemDescription,
  LayoutSectionItemFootnote,
  LayoutSectionItemTitle,
  LayoutSectionTitle,
  LayoutStack,
} from "../settings-layout";
import { SettingsInset } from "../settings-section";

type Busy = "choose" | "reset" | ComputerPermission | null;
type SummaryState = ComputerStatus["readiness"] | "checking" | "off";

const PERMISSIONS: Array<{ id: ComputerPermission; title: string; purpose: string }> = [
  { id: "accessibility", title: "辅助功能", purpose: "在 Mac 应用中操作应用控件、鼠标和键盘。" },
  { id: "screenRecording", title: "屏幕录制", purpose: "查看应用窗口。macOS 中可能显示为“录屏与系统录音”。" },
];
const STUCK_AFTER_MS = 15_000;

const SUMMARY: Record<SummaryState, { icon: LucideIcon; label: string; tile: string }> = {
  ready: { icon: MonitorCheck, label: "就绪", tile: "bg-green-3 text-green-11" },
  "setup-required": { icon: MonitorCog, label: "需要设置", tile: "bg-amber-3 text-amber-11" },
  unsupported: { icon: MonitorOff, label: "不支持", tile: "bg-muted text-muted-foreground" },
  unavailable: { icon: MonitorX, label: "不可用", tile: "bg-muted text-muted-foreground" },
  checking: { icon: Monitor, label: "正在检查", tile: "bg-muted text-muted-foreground" },
  off: { icon: Lock, label: "未开启", tile: "bg-muted text-muted-foreground" },
};

const SEEN = "智能体可以看到其正在使用的应用窗口，相关内容会发送至您的 AI 模型提供商。";

const message = (cause: unknown) => cause instanceof Error ? cause.message : String(cause);

export function ComputerUseView() {
  const enabled = isElectronRuntime();
  return <ComputerUseSettings enabled={enabled} />;
}

export function ComputerUseSettings({ enabled }: { enabled: boolean }) {
  const [status, setStatus] = useState<ComputerStatus | null>(null);
  const [readError, setReadError] = useState("");
  const [actionError, setActionError] = useState("");
  const [busy, setBusy] = useState<Busy>(null);
  const [opened, setOpened] = useState<Partial<Record<ComputerPermission, number>>>({});
  const [now, setNow] = useState(Date.now);
  const generation = useRef(0);
  const reading = useRef(false);
  const changing = useRef(false);

  async function refresh() {
    if (reading.current || changing.current) return;
    reading.current = true;
    const current = generation.current;
    try {
      const next = await desktopBridge.computerStatus();
      if (current !== generation.current) return;
      setStatus(next);
      setReadError("");
    } catch (cause) {
      if (current === generation.current) setReadError(message(cause));
    } finally {
      reading.current = false;
    }
  }
  const readLatest = useEffectEvent(refresh);
  useEffect(() => {
    if (!enabled) return;
    void readLatest();
    const update = () => { if (document.visibilityState === "visible") void readLatest(); };
    const timer = window.setInterval(update, 1_500);
    window.addEventListener("focus", update);
    document.addEventListener("visibilitychange", update);
    return () => {
      generation.current++;
      window.clearInterval(timer);
      window.removeEventListener("focus", update);
      document.removeEventListener("visibilitychange", update);
      void desktopBridge.computerDismissSetup().catch(() => {});
    };
  }, [enabled]);

  const granted = status?.readiness === "ready";
  useEffect(() => {
    if (!Object.keys(opened).length || granted) return;
    const timer = window.setInterval(() => setNow(Date.now()), 1_000);
    return () => window.clearInterval(timer);
  }, [opened, granted]);

  async function act(action: Exclude<Busy, null>, run: () => Promise<ComputerStatus | unknown>) {
    if (changing.current) return;
    changing.current = true;
    const current = ++generation.current;
    setBusy(action);
    setActionError("");
    try {
      const next = await run();
      if (action === "choose" && current === generation.current) setStatus(next as ComputerStatus);
    } catch (cause) {
      if (current === generation.current) setActionError(message(cause));
    } finally {
      changing.current = false;
      if (current === generation.current) {
        setBusy(null);
        void refresh();
      }
    }
  }

  const openPermission = (permission: ComputerPermission) => {
    setOpened((current) => ({ ...current, [permission]: Date.now() }));
    void act(permission, () => desktopBridge.computerSetup(permission));
  };

  if (!enabled) {
    return (
      <LayoutStack>
        <Summary state="off" detail="此应用中未开启计算机操作功能。" />
      </LayoutStack>
    );
  }

  const targets = status?.targets ?? [];
  const computer = targets.find((target) => target.id === status?.targetId)?.label ?? "这台计算机";
  const entry = status?.entry.name ?? "OpenWork";
  const verified = readError ? undefined : status?.permissions;
  const missing = PERMISSIONS.filter((permission) => verified?.[permission.id] !== true);
  const nextPermission = missing[0]?.id;
  const showPermissions = status?.placement === "local" && isMacPlatform() && !["unsupported", "unavailable"].includes(status.readiness);
  const helper = <span className="font-medium text-foreground" data-testid="settings-computer-entry">{entry}</span>;
  const state: SummaryState = readError ? "unavailable" : status?.readiness ?? "checking";
  const detail = readError ? `无法检查此计算机。${readError}`
    : !status ? undefined
      : status.readiness === "ready" ? `每次对话都可以使用${status.placement === "local" ? "这台计算机" : computer}上的应用。智能体工作时，对话界面会显示实时画面，并提供“接管”和“停止”按钮。`
        : showPermissions && status.readiness === "setup-required" ? (missing.length === 1 ? `请在下方开启“${missing[0].title}”。` : "请在下方开启这两项 macOS 权限。")
          : status.detail;

  return (
    <LayoutStack>
      <Summary state={state} detail={detail} error={actionError}>
        {targets.length > 1 ? (
          <Select
            value={status?.targetId}
            items={targets.map((target) => ({ value: target.id, label: target.label }))}
            disabled={busy !== null}
            onValueChange={(value) => {
              if (value && value !== status?.targetId) void act("choose", () => desktopBridge.computerChoose(value));
            }}
          >
            <SelectTrigger className="w-44" aria-label="计算机" data-testid="settings-computer-target">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectGroup>
                {targets.map((target) => <SelectItem key={target.id} value={target.id}>{target.label}</SelectItem>)}
              </SelectGroup>
            </SelectContent>
          </Select>
        ) : status ? <span className="text-sm text-muted-foreground">{computer}</span> : null}
      </Summary>

      {showPermissions ? (
        <LayoutSection>
          <Group
            title="macOS 权限"
            count={verified ? `已开启 ${PERMISSIONS.length - missing.length} / ${PERMISSIONS.length} 项` : undefined}
            footnote={missing.length
              ? <>请在“系统设置”中开启 {helper}，这是 OpenWork 用于计算机操作的辅助组件。如果 macOS 提示“退出并重新打开”，任选其一即可，OpenWork 将保持打开状态。{SEEN}</>
              : <>macOS 会将这两项权限列在 {helper} 名下，这是 OpenWork 用于计算机操作的辅助组件。{SEEN}</>}
          >
            {PERMISSIONS.map((permission) => {
              const on = verified?.[permission.id] === true;
              const openedAt = opened[permission.id];
              const waiting = !on && openedAt !== undefined;
              const stuck = waiting && now - openedAt > STUCK_AFTER_MS;
              return (
                <Row key={permission.id} data-testid={`settings-computer-permission-${permission.id}`} data-state={on ? "done" : waiting ? "waiting" : "todo"}>
                  <span className="flex h-5 shrink-0 items-center" aria-hidden>
                    {on ? <CircleCheck className="size-4 text-green-11" />
                      : waiting ? <LoaderCircle className="size-4 animate-spin text-amber-11 motion-reduce:animate-none" />
                        : <CircleDashed className="size-4 text-muted-foreground" />}
                  </span>
                  <RowText>
                    <LayoutSectionItemTitle>{permission.title}</LayoutSectionItemTitle>
                    <LayoutSectionItemDescription>{permission.purpose}</LayoutSectionItemDescription>
                    {stuck ? (status?.entry.ours
                      ? <div className="-ml-3 pt-1"><Button size="sm" variant="ghost" disabled={busy !== null} aria-busy={busy === "reset"} data-testid={`settings-computer-reset-${permission.id}`} onClick={() => void act("reset", () => desktopBridge.computerResetPermission(permission.id))}>已开启但未生效？重置并重新请求</Button></div>
                      : <LayoutSectionItemFootnote className="pt-1">已开启但未生效？请点击减号按钮从列表中移除 {entry}，然后重新添加。</LayoutSectionItemFootnote>) : null}
                  </RowText>
                  <div className="ml-auto flex shrink-0 items-center gap-3 self-center">
                    <span className={cn("text-sm", on ? "text-muted-foreground" : waiting ? "text-amber-11" : "sr-only")}>
                      {on ? "已开启" : waiting ? "正在等待 macOS" : "已关闭"}
                    </span>
                    {!on ? (
                      <Button size="sm" variant={nextPermission === permission.id ? "default" : "outline"} disabled={busy !== null || !verified} aria-busy={busy === permission.id} onClick={() => openPermission(permission.id)}>
                        打开{permission.title}
                      </Button>
                    ) : null}
                  </div>
                </Row>
              );
            })}
          </Group>
        </LayoutSection>
      ) : null}
    </LayoutStack>
  );
}

function Summary({ state, detail, error, children }: { state: SummaryState; detail?: string; error?: string; children?: ReactNode }) {
  const { icon: Icon, label, tile } = SUMMARY[state];
  return (
    <SettingsInset className="flex items-center gap-4 border-border">
      <div aria-hidden className={cn("flex size-10 shrink-0 items-center justify-center rounded-lg", tile)}>
        <Icon className="size-5" />
      </div>
      <div className="flex min-w-0 flex-1 flex-col gap-0.5">
        <div
          role="status"
          data-testid={state === "off" ? undefined : "settings-computer-status"}
          data-state={state}
          className="text-sm font-medium text-foreground"
        >
          {state === "checking" ? <><span className="sr-only">{label}</span><Skeleton className="my-1 h-3 w-16 rounded-sm motion-reduce:animate-none" /></> : label}
        </div>
        {detail ? <p className="text-sm text-muted-foreground">{detail}</p>
          : state === "checking" ? <Skeleton className="my-1 h-3 w-72 max-w-full rounded-sm motion-reduce:animate-none" /> : null}
        {error ? <p role="alert" className="text-sm text-red-11">{error}</p> : null}
      </div>
      {children}
    </SettingsInset>
  );
}

function Group({ title, count, footnote, children }: { title: string; count?: string; footnote?: ReactNode; children: ReactNode }) {
  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-baseline justify-between gap-3">
        <LayoutSectionTitle>{title}</LayoutSectionTitle>
        {count ? <span className="text-sm tabular-nums text-muted-foreground">{count}</span> : null}
      </div>
      <ul className="flex flex-col divide-y divide-border border-y border-border">{children}</ul>
      {footnote ? <LayoutSectionItemFootnote>{footnote}</LayoutSectionItemFootnote> : null}
    </div>
  );
}

function Row({ className, ...props }: ComponentProps<"li">) {
  return <li className={cn("flex min-h-12 flex-wrap items-start gap-x-3 gap-y-2 py-3", className)} {...props} />;
}

function RowText({ children }: { children: ReactNode }) {
  return <div className="flex min-w-0 flex-1 basis-64 flex-col gap-0.5">{children}</div>;
}

export type FileSendGrantsClient = Pick<OpenworkServerClient, "listFileSendGrants" | "removeFileSendGrant">;

const FILE_SEND_KINDS: Record<string, string> = {
  drive_upload_file: "上传到 Google Drive",
  drive_push_file: "将文件保存回原云端硬盘",
  gmail_create_draft_with_attachments: "将文件附加到 Gmail 草稿",
  outlook_create_draft_with_attachments: "将文件附加到 Outlook 草稿",
};

export function RememberedFileSends({ client }: { client?: FileSendGrantsClient | null }) {
  const [state, setState] = useState<FileSendGrants | null>(null);
  const [error, setError] = useState("");
  const [removing, setRemoving] = useState<string | null>(null);
  const generation = useRef(0);

  async function refresh() {
    const current = ++generation.current;
    setError("");
    if (!client) { setState(null); return; }
    try {
      const next = await client.listFileSendGrants();
      if (current === generation.current) setState(next);
    } catch (cause) {
      if (current === generation.current) { setState(null); setError(`无法检查始终允许的文件发送权限，请重试。${message(cause)}`); }
    }
  }
  const readLatest = useEffectEvent(refresh);
  useEffect(() => {
    void readLatest();
    const focus = () => { if (document.visibilityState === "visible") void readLatest(); };
    window.addEventListener("focus", focus);
    document.addEventListener("visibilitychange", focus);
    window.addEventListener(denSessionUpdatedEvent, focus);
    window.addEventListener(denSettingsChangedEvent, focus);
    return () => {
      generation.current++;
      window.removeEventListener("focus", focus);
      document.removeEventListener("visibilitychange", focus);
      window.removeEventListener(denSessionUpdatedEvent, focus);
      window.removeEventListener(denSettingsChangedEvent, focus);
    };
  }, [client]);

  async function remove(id: string) {
    if (removing || !client) return;
    const current = ++generation.current;
    setRemoving(id);
    setError("");
    try {
      const next = await client.removeFileSendGrant(id);
      if (current === generation.current) setState(next);
    } catch (cause) {
      if (current === generation.current) setError(`无法移除权限，请重试。${message(cause)}`);
    } finally {
      setRemoving(null);
    }
  }

  const grants = state?.enabled ? state.grants : [];
  if (!grants.length && !error) return null;
  return (
    <LayoutSection id="always-allowed-file-sends">
      <Group title="始终允许的文件发送" count={grants.length ? `${grants.length}` : undefined}>
        {grants.map((grant) => {
          const kind = FILE_SEND_KINDS[grant.kind] ?? grant.kind;
          return (
            <Row key={grant.id} className="items-center">
              <RowText>
                <LayoutSectionItemTitle className="flex-wrap gap-x-3">{kind}</LayoutSectionItemTitle>
                <LayoutSectionItemDescription className="break-all text-xs">
                  <span dir="ltr" className="font-mono">{grant.directory}</span> 中的文件，使用{grant.account === "source" ? "各文件原本所属的账号" : <span dir="ltr" className="font-mono">{grant.account}</span>}
                </LayoutSectionItemDescription>
              </RowText>
              <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={removing !== null} aria-busy={removing === grant.id} aria-label={`移除：从 ${grant.directory} ${kind}`} onClick={() => void remove(grant.id)}>移除</Button>
            </Row>
          );
        })}
        {error ? (
          <Row className="items-center">
            <div role="alert" className="min-w-0 flex-1 basis-64 text-sm text-red-11">{error}</div>
            <Button size="sm" variant="outline" className="ml-auto shrink-0" onClick={() => void refresh()}>重试</Button>
          </Row>
        ) : null}
      </Group>
    </LayoutSection>
  );
}

export function RememberedFileSharing() {
  const [state, setState] = useState<DesktopCommandResult<"computerListFileGrants"> | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [removing, setRemoving] = useState<string | null>(null);
  const generation = useRef(0);

  async function refresh(clearIdentity = false) {
    const current = ++generation.current;
    setState((previous) => clearIdentity ? null : previous ? { enabled: previous.enabled, grants: [] } : null);
    setLoading(true);
    setError("");
    try {
      const next = await desktopBridge.computerListFileGrants();
      if (current === generation.current) setState(next);
    } catch (cause) {
      if (current === generation.current) setError(`无法检查已记住的文件共享权限，请重试。${message(cause)}`);
    } finally {
      if (current === generation.current) setLoading(false);
    }
  }
  const readLatest = useEffectEvent(refresh);
  useEffect(() => {
    if (!isElectronRuntime()) return;
    void readLatest(true);
    const focus = () => { if (document.visibilityState === "visible") void readLatest(); };
    const identity = () => { void readLatest(true); };
    window.addEventListener("focus", focus);
    document.addEventListener("visibilitychange", focus);
    window.addEventListener(denSessionUpdatedEvent, identity);
    window.addEventListener(denSettingsChangedEvent, identity);
    return () => {
      generation.current++;
      window.removeEventListener("focus", focus);
      document.removeEventListener("visibilitychange", focus);
      window.removeEventListener(denSessionUpdatedEvent, identity);
      window.removeEventListener(denSettingsChangedEvent, identity);
    };
  }, []);

  async function remove(id: string) {
    if (removing) return;
    const current = generation.current;
    setRemoving(id);
    setError("");
    try {
      const result = await desktopBridge.computerRemoveFileGrant(id);
      if (!result.ok) throw new Error("未能移除权限。");
      if (current === generation.current) await refresh();
    } catch (cause) {
      if (current === generation.current) setError(`无法移除权限，请重试。${message(cause)}`);
    } finally {
      setRemoving(null);
    }
  }

  if (!state?.enabled && !error) return null;
  const grants = state?.grants ?? [];
  return (
    <LayoutSection id="remembered-file-sharing">
      <Group
        title="已记住的文件共享"
        count={!loading && grants.length ? `${grants.length} 个文件夹` : undefined}
      >
        {loading ? (
          <Row aria-label="正在检查已记住的文件共享" className="items-center">
            <RowText>
              <Skeleton className="my-1 h-3 w-48 rounded-sm motion-reduce:animate-none" />
              <Skeleton className="my-1 h-3 w-72 max-w-full rounded-sm motion-reduce:animate-none" />
            </RowText>
            <Skeleton className="ml-auto h-8 w-18 shrink-0 rounded-xl motion-reduce:animate-none" />
          </Row>
        ) : grants.map((grant) => (
          <Row key={grant.id} className="items-center">
            <RowText>
              <LayoutSectionItemTitle className="flex-wrap gap-x-3 break-all">
                <span dir="ltr" className="font-mono">{grant.origin}</span>
                {grant.blocked ? <span role="status" className="inline-flex items-center gap-1 text-xs font-normal text-muted-foreground"><Lock aria-hidden className="size-3" />已被您的组织阻止</span> : null}
              </LayoutSectionItemTitle>
              <LayoutSectionItemDescription className="break-all font-mono text-xs"><span dir="ltr">{grant.folder}</span></LayoutSectionItemDescription>
            </RowText>
            <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={removing !== null} aria-busy={removing === grant.id} aria-label={`移除与 ${grant.origin} 共享的文件夹 ${grant.folder}`} onClick={() => void remove(grant.id)}>移除</Button>
          </Row>
        ))}
        {!loading && !error && state?.enabled && !grants.length ? (
          <Row className="items-center">
            <LayoutSectionItemDescription>尚无自动共享的文件夹。在批准浏览器上传时选择一个文件夹即可将其记住。</LayoutSectionItemDescription>
          </Row>
        ) : null}
        {error ? (
          <Row className="items-center">
            <div role="alert" className="min-w-0 flex-1 basis-64 text-sm text-red-11">{error}</div>
            <Button size="sm" variant="outline" className="ml-auto shrink-0" onClick={() => void refresh()}>重试</Button>
          </Row>
        ) : null}
      </Group>
    </LayoutSection>
  );
}

const PRIVATE_VALUES_REFRESH_MS = 15_000;

const PRIVATE_VALUE_SWITCHES: Array<{ name: PrivateValueSwitch; title: string; description: string }> = [
  { name: "commands", title: "从命令获取私密值", description: "OpenWork 会运行您批准的命令（例如密码管理器命令），并将其输出直接填入所需位置：网站输入框、程序或请求。" },
  { name: "paste", title: "将私密值粘贴到卡片中", description: "智能体请求时，您将值粘贴到 OpenWork 自己的卡片中，它会直接传递到所需位置。" },
  { name: "keep", title: "在当前对话中保留已粘贴的值", description: "允许在当前对话结束或 OpenWork 退出前保留您粘贴的值，避免重复粘贴。" },
];

const PRIVATE_VALUE_RESULTS: Record<string, string> = {
  filled: "已填充",
  declined: "您已拒绝",
  blocked: "已被您的组织阻止",
  off: "已在此关闭",
};

const PRIVATE_VALUE_SOURCES: Record<PrivateValueSettings["recent"][number]["source"], string> = {
  command: "来自命令",
  paste: "手动粘贴",
  kept: "保留用于当前对话",
};

function OrganizationSet({ children = "由您的组织设置" }: { children?: ReactNode }) {
  return <span role="status" className="inline-flex items-center gap-1 text-xs font-normal text-muted-foreground"><Lock aria-hidden className="size-3" />{children}</span>;
}

const PRIVATE_VALUE_APPROVALS: Record<NonNullable<PrivateValueSettings["recent"][number]["approval"]>, string> = {
  once: "单次批准",
  chat: "当前对话始终允许",
  always: "所有对话始终允许",
};

export function PrivateValues() {
  const identity = useSyncExternalStore(subscribeGatewayUsageScope, () => readGatewayUsageScope().generation);
  const listed = useQuery({
    queryKey: ["private-values", identity],
    queryFn: () => desktopBridge.computerListPrivateValues(),
    enabled: isElectronRuntime(),
    gcTime: 0,
    retry: false,
    refetchOnMount: "always",
    refetchOnWindowFocus: "always",
    refetchInterval: PRIVATE_VALUES_REFRESH_MS,
  });
  const [failed, setFailed] = useState("");
  const [changing, setChanging] = useState<string | null>(null);
  const state = listed.data;
  const error = failed || (listed.error ? `无法检查私密值，请重试。${message(listed.error)}` : "");

  async function refresh() {
    setFailed("");
    await listed.refetch();
  }

  async function change(id: string, problem: string, action: () => Promise<{ ok: boolean }>) {
    if (changing) return;
    setChanging(id);
    setFailed("");
    try {
      if (!(await action()).ok) throw new Error("未发生任何更改。");
      await listed.refetch();
    } catch (cause) {
      setFailed(`${problem} 请重试。${message(cause)}`);
    } finally {
      setChanging(null);
    }
  }

  if (!state?.enabled) return null;
  const { organization, switches, always, kept, remembered, terminal, recent } = state;
  const locked: Record<PrivateValueSwitch, boolean> = {
    commands: organization.commands === "blocked",
    paste: organization.paste === "blocked",
    keep: organization.paste === "blocked",
  };
  const on: Record<PrivateValueSwitch, boolean> = {
    commands: switches.commands && !locked.commands,
    paste: switches.paste && !locked.paste,
    keep: switches.keep && switches.paste && !locked.keep,
  };
  const notes = [
    organization.fills === "blocked" ? "您的组织禁止在网站上填充私密值。"
      : organization.fills === "limited" ? "您的组织限制了可填充私密值的网站范围。"
      : organization.fills === "ask" ? "您的组织要求每次填充前都进行询问，因此不提供“始终允许”选项。" : null,
    organization.runs === "blocked" ? "您的组织禁止向程序传递私密值。"
      : organization.runs === "limited" ? "您的组织限制了可接收私密值的程序范围。" : null,
  ].filter((note): note is string => note !== null);
  const everywhere = always.filter((grant) => grant.scope === "always");
  const inChat = always.filter((grant) => grant.scope !== "always");
  const keptOut = terminal.programs.length + terminal.commands.length;
  const grantRow = (grant: PrivateValueSettings["always"][number]) => (
    <Row key={grant.id} className="items-center" data-testid="settings-private-values-always" data-scope={grant.scope === "always" ? "always" : "chat"}>
      <RowText>
        <LayoutSectionItemTitle className="flex-wrap gap-x-3 break-all">
          <span dir="ltr" className="font-mono">{grant.site}</span>
          {grant.blocked ? <OrganizationSet>已被您的组织阻止</OrganizationSet> : null}
        </LayoutSectionItemTitle>
        <LayoutSectionItemDescription className="break-all text-xs">
          {grant.command === undefined
            ? <><span dir="ltr" className="font-mono">{grant.field}</span> 字段，来自您在当前对话中保留的值</>
            : <>{grant.field} 字段，来自命令 <span dir="ltr" className="font-mono">{grant.command}</span></>}
        </LayoutSectionItemDescription>
      </RowText>
      <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={changing !== null} aria-busy={changing === grant.id} data-testid="settings-private-values-always-remove" aria-label={`在将 ${grant.command ?? "保留的值"} 用于 ${grant.site} 前再次询问`} onClick={() => void change(grant.id, "无法移除。", () => desktopBridge.computerRemovePrivateValue("always", grant.id))}>移除</Button>
    </Row>
  );
  return (
    <LayoutSection id="private-values">
      <Group
        title="私密值"
        footnote={<>密码、验证码及智能体在不可见内容的情况下填入网站、程序或请求的其他值。每次使用前，您都会在对话卡片中批准：单次、当前对话或始终允许。{notes.length ? <> <span data-testid="settings-private-values-organization">{notes.join(" ")}</span></> : null}</>}
      >
        {PRIVATE_VALUE_SWITCHES.map(({ name, title, description }) => (
          <Row key={name} className="items-center" data-testid={`settings-private-values-${name}`}>
            <RowText>
              <LayoutSectionItemTitle className="flex-wrap gap-x-3">
                {title}
                {locked[name] ? <OrganizationSet />
                  : name === "commands" && organization.commands === "limited" ? <OrganizationSet>部分命令由您的组织设置</OrganizationSet> : null}
              </LayoutSectionItemTitle>
              <LayoutSectionItemDescription>{description}</LayoutSectionItemDescription>
            </RowText>
            <Switch
              className="ml-auto shrink-0"
              aria-label={title}
              checked={on[name]}
              disabled={locked[name] || changing !== null || (name === "keep" && !on.paste)}
              onCheckedChange={(checked) => void change(name, "无法更改此设置。", () => desktopBridge.computerSetPrivateValueSwitch(name, checked))}
            />
          </Row>
        ))}
        {error ? (
          <Row className="items-center">
            <div role="alert" className="min-w-0 flex-1 basis-64 text-sm text-red-11">{error}</div>
            <Button size="sm" variant="outline" className="ml-auto shrink-0" onClick={() => void refresh()}>重试</Button>
          </Row>
        ) : null}
      </Group>
      {everywhere.length ? (
        <Group title="在所有对话中免询问始终使用" count={`${everywhere.length} 项`} footnote="会为您的账号保留在此计算机上，直到您将其移除。每条记录仅精确对应所显示的命令和位置，不涉及其他内容，且不会保存任何实际值。">
          {everywhere.map(grantRow)}
        </Group>
      ) : null}
      {inChat.length ? (
        <Group title="在单个对话中免询问始终使用" count={`${inChat.length} 项`} footnote="每条记录仅在您选择“始终允许”的对话中有效，直到 OpenWork 退出。">
          {inChat.map(grantRow)}
        </Group>
      ) : null}
      {remembered.length ? (
        <Group title="已记住的命令" count={`${remembered.length} 条命令`} footnote="您要求 OpenWork 记住作为来源的命令。智能体仅知道这些命令存在，以便在新对话中提及它们。记住命令不代表授予权限：每次使用前仍会向您请求批准。">
          {remembered.map((entry) => (
            <Row key={entry.id} className="items-center" data-testid="settings-private-values-remembered">
              <RowText>
                <LayoutSectionItemTitle className="flex-wrap gap-x-3 break-all">
                  <span dir="ltr" className="font-mono">{entry.command}</span>
                  {entry.blocked ? <OrganizationSet>已被您的组织阻止</OrganizationSet> : null}
                </LayoutSectionItemTitle>
                <LayoutSectionItemDescription className="break-all text-xs">首次用于 <span dir="ltr" className="font-mono">{entry.label}</span></LayoutSectionItemDescription>
              </RowText>
              <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={changing !== null} aria-busy={changing === entry.id} data-testid="settings-private-values-remembered-remove" aria-label={`忘记命令 ${entry.command}`} onClick={() => void change(entry.id, "无法忘记该项。", () => desktopBridge.computerRemovePrivateValue("remembered", entry.id))}>忘记</Button>
            </Row>
          ))}
        </Group>
      ) : null}
      {kept.length ? (
        <Group title="为对话保留的值" count={`${kept.length} 项`} footnote="仅保存在内存中，绝不写入磁盘，直到对话结束或 OpenWork 退出。">
          {kept.map((entry) => (
            <Row key={entry.id} className="items-center" data-testid="settings-private-values-kept">
              <RowText>
                <LayoutSectionItemTitle className="break-all">{entry.label}</LayoutSectionItemTitle>
                <LayoutSectionItemDescription className="break-all text-xs">
                  {entry.program ? <>用于 <span dir="ltr" className="font-mono">{entry.program}</span> 的密钥</> : <span dir="ltr" className="font-mono">{entry.site}</span>}
                </LayoutSectionItemDescription>
              </RowText>
              <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={changing !== null} aria-busy={changing === entry.id} aria-label={`忘记 ${entry.label}`} onClick={() => void change(entry.id, "无法忘记该项。", () => desktopBridge.computerRemovePrivateValue("kept", entry.id))}>忘记</Button>
            </Row>
          ))}
        </Group>
      ) : null}
      {keptOut ? (
        <Group
          title="禁止在智能体终端中运行的来源"
          count={`${keptOut} 项`}
          footnote={terminal.kept
            ? <>智能体曾将这些列为私密值来源，因此其自身终端会拒绝直接运行它们，并改用卡片输入。<span data-testid="settings-private-values-terminal-set">由您的组织设置{terminal.setBy ? `（${terminal.setBy}）` : ""}。</span></>
            : "智能体曾将这些列为私密值来源。由于您的组织允许智能体在其自身终端中运行它们，目前均未被拒绝。"}
        >
          {terminal.programs.map((entry) => (
            <Row key={entry.id} className="items-center" data-testid="settings-private-values-terminal" data-kind="program">
              <RowText>
                <LayoutSectionItemTitle className="break-all"><span dir="ltr" className="font-mono">{entry.program}</span></LayoutSectionItemTitle>
                <LayoutSectionItemDescription className="text-xs">
                  {entry.general
                    ? "未被拒绝。早期版本完整记录了这个通用程序；从现在起，仅精确指定的命令会被拒绝。"
                    : "此程序的所有使用均会被拒绝。"}
                </LayoutSectionItemDescription>
              </RowText>
              {entry.removable
                ? <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={changing !== null} aria-busy={changing === entry.id} data-testid="settings-private-values-terminal-remove" aria-label={`允许智能体再次在其终端中运行 ${entry.program}`} onClick={() => void change(entry.id, "无法移除。", () => desktopBridge.computerRemovePrivateValue("source", entry.id))}>移除</Button>
                : <span className="ml-auto shrink-0"><OrganizationSet /></span>}
            </Row>
          ))}
          {terminal.commands.map((entry) => (
            <Row key={entry.id} className="items-center" data-testid="settings-private-values-terminal" data-kind="command">
              <RowText>
                <LayoutSectionItemTitle className="break-all"><span dir="ltr" className="font-mono">{entry.command}</span></LayoutSectionItemTitle>
                <LayoutSectionItemDescription className="text-xs">仅拒绝带有这些参数的此命令，该程序的其他用法不受影响。</LayoutSectionItemDescription>
              </RowText>
              {entry.removable
                ? <Button size="sm" variant="outline" className="ml-auto shrink-0" disabled={changing !== null} aria-busy={changing === entry.id} data-testid="settings-private-values-terminal-remove" aria-label={`允许智能体再次在其终端中运行 ${entry.command}`} onClick={() => void change(entry.id, "无法移除。", () => desktopBridge.computerRemovePrivateValue("source", entry.id))}>移除</Button>
                : <span className="ml-auto shrink-0"><OrganizationSet /></span>}
            </Row>
          ))}
        </Group>
      ) : null}
      {recent.length ? (
        <Group title="近期填充记录" footnote="自 OpenWork 本次启动以来。不会记录任何实际值。">
          {recent.map((entry, index) => (
            <Row key={`${entry.at}-${index}`} className="items-center" data-testid="settings-private-values-recent" data-result={entry.result}>
              <RowText>
                <LayoutSectionItemTitle className="break-all"><span dir="ltr" className="font-mono">{entry.site}</span></LayoutSectionItemTitle>
                <LayoutSectionItemDescription className="break-all text-xs">
                  {entry.field} 字段，{PRIVATE_VALUE_SOURCES[entry.source]}{entry.program ? <> (<span dir="ltr" className="font-mono">{entry.program}</span>)</> : null}{entry.approval ? <>，{PRIVATE_VALUE_APPROVALS[entry.approval]}</> : null}
                </LayoutSectionItemDescription>
              </RowText>
              <span className="ml-auto shrink-0 text-sm text-muted-foreground">
                {PRIVATE_VALUE_RESULTS[entry.result] ?? "未填充"} · <time dateTime={new Date(entry.at).toISOString()}>{new Date(entry.at).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}</time>
              </span>
            </Row>
          ))}
        </Group>
      ) : null}
    </LayoutSection>
  );
}
