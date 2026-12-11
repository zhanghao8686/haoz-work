/** @jsxImportSource react */
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Laptop, Triangle } from "lucide-react";
import type { RemoteSessionAccessMode } from "@openwork/types/automations";
import type { RemoteSessionAccessState } from "@/app/lib/desktop";
import { Button } from "@/components/ui/button";
import { DropdownMenu, DropdownMenuContent, DropdownMenuRadioGroup, DropdownMenuRadioItem, DropdownMenuTrigger } from "@/components/ui/dropdown-menu";
import { toast } from "@/components/ui/sonner";
import { ComposerNoticeCard } from "../cloud/gateway-usage-panel";
import { lockedReason, sessionAccessQueryKey } from "./session-access-section";

export type RemoteAccessAskLevel = Exclude<RemoteSessionAccessMode, "off">;
export type RemoteAccessAskOption = { mode: RemoteAccessAskLevel; label: string; description: string; locked: string | null };

const LEVELS: ReadonlyArray<Omit<RemoteAccessAskOption, "locked">> = [
  { mode: "all", label: "允许所有任务", description: "在此启动任务，并打开、继续、停止和回复此计算机上的任何会话（包括您自己启动的会话）。" },
  { mode: "created", label: "允许启动任务", description: "在此启动任务，并仅可跟进、继续和回复由它们自己启动的任务。" },
];

const SAVED: Record<RemoteSessionAccessMode, string> = {
  all: "已允许在此计算机上执行所有任务",
  created: "已允许在此计算机上启动任务",
  off: "此计算机将继续对其他设备保持关闭",
};

const ASK_REFRESH_MS = 60_000;

export function remoteAccessAsk(state: RemoteSessionAccessState | undefined): { options: RemoteAccessAskOption[]; initial: RemoteAccessAskOption } | null {
  if (!state || !state.connected || !state.optIn || state.mode !== null) return null;
  const options = LEVELS.map(level => ({ ...level, locked: lockedReason(level.mode, state) }));
  const initial = options.find(option => option.locked === null);
  return initial ? { options, initial } : null;
}

export function RemoteAccessAsk() {
  const bridge = typeof window === "undefined" ? undefined : window.__OPENWORK_ELECTRON__?.remoteSessionAccess;
  if (!bridge?.get || !bridge.set) return null;
  return <RemoteAccessAskCard read={bridge.get} write={bridge.set} />;
}

export function RemoteAccessAskCard({ read, write }: {
  read: () => Promise<RemoteSessionAccessState>;
  write: (mode: RemoteSessionAccessMode) => Promise<RemoteSessionAccessState>;
}) {
  const client = useQueryClient();
  const query = useQuery({
    queryKey: sessionAccessQueryKey,
    queryFn: () => read(),
    retry: false,
    refetchInterval: current => current.state.data?.mode ? false : ASK_REFRESH_MS,
  });
  const [picked, setPicked] = useState<RemoteAccessAskLevel | null>(null);
  const [saving, setSaving] = useState(false);
  const ask = remoteAccessAsk(query.data);
  if (!ask) return null;
  const level = ask.options.find(option => option.mode === picked && option.locked === null) ?? ask.initial;

  async function choose(mode: RemoteSessionAccessMode) {
    setSaving(true);
    try {
      client.setQueryData(sessionAccessQueryKey, await write(mode));
      toast.success(`${SAVED[mode]}。可在“设置 › 设备”中更改。`);
    } catch {
      toast.error("无法保存此选择，请重试。");
    }
    setSaving(false);
  }

  return (
    <div role="status">
      <ComposerNoticeCard
        testId="remote-access-ask"
        icon={<Laptop />}
        title="允许 Workbot 和您的其他设备在此计算机上工作吗？"
        actions={<>
          <Button size="sm" variant="ghost" disabled={saving} onClick={() => void choose("off")}>保持关闭</Button>
          <div className="flex items-center rounded-xl shadow-xs/5">
            <Button size="sm" className="rounded-e-none border-e-0 pe-1.5 shadow-none before:rounded-e-none" disabled={saving} data-testid="remote-access-ask-allow" onClick={() => void choose(level.mode)}>{level.label}</Button>
            <DropdownMenu>
              <DropdownMenuTrigger render={<Button size="sm" className="rounded-s-none border-s-0 pe-2.5 ps-1 shadow-none before:rounded-s-none" disabled={saving} aria-label="选择允许的权限" />}>
                <Triangle aria-hidden="true" fill="currentColor" strokeWidth={0} className="size-1.5 rotate-180 opacity-55" />
              </DropdownMenuTrigger>
              <DropdownMenuContent align="end" className="w-80">
                <DropdownMenuRadioGroup value={level.mode} onValueChange={next => { if (next === "all" || next === "created") setPicked(next); }}>
                  {ask.options.map(option => (
                    <DropdownMenuRadioItem key={option.mode} value={option.mode} disabled={option.locked !== null} closeOnClick className="items-start">
                      <span className="flex min-w-0 flex-col gap-0.5">
                        <span>{option.label}</span>
                        <span className="text-xs font-normal text-muted-foreground">{option.locked ?? option.description}</span>
                      </span>
                    </DropdownMenuRadioItem>
                  ))}
                </DropdownMenuRadioGroup>
              </DropdownMenuContent>
            </DropdownMenu>
          </div>
        </>}
      />
    </div>
  );
}
