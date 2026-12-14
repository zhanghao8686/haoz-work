import { useId, useState, useSyncExternalStore, type ReactNode } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, ChevronRight, Clock, Gauge, LockKeyhole } from "lucide-react";
import { useNavigate } from "react-router";
import type { GatewayUsageBucket, GatewayUsageStatus } from "@openwork/types/den/gateway-usage-limits";
import { readGatewayUsageScope as readScope, subscribeGatewayUsageScope } from "@/app/lib/gateway-usage-scope";
import { Button } from "@/components/ui/button";
import { DropdownMenuItem } from "@/components/ui/dropdown-menu";
import { Progress } from "@/components/ui/progress";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import {
  allGatewayUsageBuckets,
  formatGatewayMoney,
  formatGatewayReset,
  gatewayIncreaseMicroUsd,
  gatewayPercentLeft,
  gatewayPeriodLabels,
  gatewayUsageLimitGroups,
  gatewayPeriodPossessives,
} from "./gateway-usage-state";
import { useGatewayUsage } from "./use-gateway-usage";
import { GatewayMemberUsageSections, UsageSettingsSection } from "./gateway-member-usage-section";
import { gatewayApprovalKey, useGatewayApprovalDismissals } from "./gateway-usage-approval-store";
import { UsageLimitCard, UsageLimitLocked, useUsageLimitViewer } from "./usage-limit-card";
import { denDashboardUrl } from "@/app/lib/den-dashboard-links";
import { openAlternativeModelPicker } from "@/app/lib/inference-access";
import { usePlatform } from "@/react-app/kernel/platform";

export const GATEWAY_USAGE_SETTINGS_PATH = "/settings/usage";

export function GatewayResetTime({ value, midSentence = false }: { value: string; midSentence?: boolean }) {
  const text = formatGatewayReset(value, Date.now());
  return <time dateTime={value} title={new Date(value).toLocaleString()}>{midSentence ? `r${text.slice(1)}` : text}</time>;
}

function exhausted(bucket: GatewayUsageBucket) {
  return bucket.usedMicroUsd >= bucket.allowanceMicroUsd;
}

function canAsk(bucket: GatewayUsageBucket) {
  return bucket.allowRequestReset && bucket.canRequestReset && bucket.resetRequestStatus !== "pending" && exhausted(bucket);
}

function longestBlock(buckets: GatewayUsageBucket[]) {
  return [...buckets].sort((a, b) => Date.parse(b.resetAt) - Date.parse(a.resetAt))[0];
}

export function ComposerNoticeCard({ icon, title, detail, actions, children, testId }: {
  icon: ReactNode; title: ReactNode; detail?: ReactNode; actions?: ReactNode; children?: ReactNode; testId?: string;
}) {
  return (
    <section data-testid={testId} className="mx-auto mb-2 flex w-full max-w-3xl flex-col gap-3 rounded-[14px] border border-border bg-background py-3 pe-3 ps-4">
      <div className="flex items-center gap-3">
        <span aria-hidden="true" className="flex shrink-0 text-foreground [&_svg]:size-4">{icon}</span>
        <div className="flex min-w-0 flex-1 flex-col">
          <h2 className="text-[13px] font-medium leading-5 text-foreground">{title}</h2>
          {detail ? <p className="text-xs leading-4 text-muted-foreground">{detail}</p> : null}
        </div>
        {actions ? <div className="flex shrink-0 items-center gap-1">{actions}</div> : null}
      </div>
      {children}
    </section>
  );
}

export function GatewayIncreaseForm({ pending, error, onSubmit, onCancel }: {
  pending: boolean; error: boolean;
  onSubmit: (reason: string) => void;
  onCancel?: () => void;
}) {
  const [reason, setReason] = useState("");
  const id = useId();
  const trimmed = reason.trim();
  return (
    <form className="flex flex-col gap-2" onSubmit={(event) => {
      event.preventDefault();
      if (!pending && trimmed && trimmed.length <= 2000) onSubmit(trimmed);
    }}>
      <label htmlFor={id} className="text-xs font-medium text-foreground">请填写申请提额或重置的原因</label>
      <Textarea id={id} required maxLength={2000} value={reason} autoFocus onChange={(event) => setReason(event.target.value)} disabled={pending} className="min-h-16" />
      {error ? <p role="alert" className="text-xs text-muted-foreground">申请未能确认，请先检查当前用量后再重试。</p> : null}
      <div className="flex items-center justify-end gap-1">
        {onCancel ? <Button type="button" size="sm" variant="ghost" disabled={pending} onClick={onCancel}>取消</Button> : null}
        <Button type="submit" size="sm" disabled={pending || !trimmed || trimmed.length > 2000}>{pending ? "提交中…" : "提交申请"}</Button>
      </div>
    </form>
  );
}

export function GatewayUsageNotice({ state, status, stale, providerName = null, canSwitchProvider = false, sessionId, messageSaved = false }: {
  state: "blocked" | "over_limit"; status: GatewayUsageStatus; stale: boolean;
  providerName?: string | null;
  canSwitchProvider?: boolean;
  sessionId?: string;
  messageSaved?: boolean;
}) {
  const navigate = useNavigate();
  const platform = usePlatform();
  const usage = useGatewayUsage(true);
  const [asking, setAsking] = useState(false);
  const viewer = useUsageLimitViewer();
  const buckets = status.buckets.filter((bucket) => exhausted(bucket) && (state !== "blocked" || bucket.hardLimit));
  const bucket = longestBlock(buckets);
  if (!bucket) return null;
  const seeUsage = <Button size="sm" variant="ghost" className="text-muted-foreground" onClick={() => navigate(GATEWAY_USAGE_SETTINGS_PATH)}>See usage</Button>;
  const staleNote = stale ? "Couldn’t refresh, showing the last known limit" : null;
  const forProvider = providerName ? ` for ${providerName}` : "";
  const switchNote = canSwitchProvider ? <span data-testid="gateway-usage-switch-provider"> Switch to a model from another provider to keep working.</span> : null;

  if (state === "over_limit") {
    return (
      <ComposerNoticeCard testId="gateway-usage-notice" icon={<Gauge />}
        title={`${formatGatewayMoney(bucket.usedMicroUsd - bucket.allowanceMicroUsd)} over ${gatewayPeriodPossessives[bucket.timeframe]} ${formatGatewayMoney(bucket.allowanceMicroUsd)}${forProvider}`}
        detail={staleNote ?? <>You can keep working. <GatewayResetTime value={bucket.resetAt} /></>}
        actions={seeUsage} />
    );
  }

  const pendingBucket = buckets.find((item) => item.resetRequestStatus === "pending");
  if (pendingBucket) {
    return (
      <ComposerNoticeCard testId="gateway-usage-notice" icon={<Clock />}
        title={`Asked for ${formatGatewayMoney(gatewayIncreaseMicroUsd(pendingBucket))} more ${gatewayPeriodLabels[pendingBucket.timeframe].toLowerCase()}${forProvider}`}
        detail={staleNote ?? <>Waiting for an admin{switchNote ? "." : null}{switchNote}</>}
        actions={seeUsage} />
    );
  }

  const askable = longestBlock(buckets.filter(canAsk));
  const amount = askable ? formatGatewayMoney(gatewayIncreaseMicroUsd(askable)) : null;
  if (asking && askable && amount) {
    return (
      <ComposerNoticeCard testId="gateway-usage-notice" icon={<LockKeyhole />}
        title={`Ask for ${amount} more ${gatewayPeriodLabels[askable.timeframe].toLowerCase()}${forProvider}`}
        detail="An admin reviews it">
        <div className="ps-7">
          <GatewayIncreaseForm pending={usage.reset.isPending} error={usage.reset.isError}
            onCancel={() => { usage.reset.reset(); setAsking(false); }}
            onSubmit={(reason) => usage.reset.mutate({ bucketId: askable.id, reason }, { onSuccess: () => setAsking(false) })} />
        </div>
      </ComposerNoticeCard>
    );
  }

  return (
    <UsageLimitCard testId="gateway-usage-notice" kind="gateway_budget" saved={messageSaved}
      title={`You’ve used ${gatewayPeriodPossessives[bucket.timeframe]} ${formatGatewayMoney(bucket.allowanceMicroUsd)}${forProvider}`}
      reset={staleNote ?? <><GatewayResetTime value={bucket.resetAt} />{switchNote}</>}
      actions={<>
        {viewer.canBuy ? <Button size="sm" onClick={() => platform.openLink(denDashboardUrl(viewer.denBaseUrl, "gatewayLimits"))}>Raise budget</Button>
          : askable && amount ? <Button size="sm" disabled={stale} onClick={() => { usage.reset.reset(); setAsking(true); }}>Ask for {amount} more</Button>
            : <UsageLimitLocked label="Ask an admin for more" reason="An admin can raise your budget" />}
        {sessionId ? <Button size="sm" variant="ghost" onClick={() => openAlternativeModelPicker(sessionId)}>Use another model</Button> : null}
        {seeUsage}
      </>} />
  );
}

function approvedUsageIncreases(status?: GatewayUsageStatus) {
  return (status ? allGatewayUsageBuckets(status) : []).filter((bucket) => bucket.resetRequestStatus === "approved"
    && bucket.extensionMicroUsd > 0 && Date.parse(bucket.resetAt) > Date.now());
}

export function GatewayUsageApprovalNotice() {
  const usage = useGatewayUsage(true);
  const dismissedKeys = useGatewayApprovalDismissals((state) => state.dismissedKeys);
  const dismiss = useGatewayApprovalDismissals((state) => state.dismiss);
  const scopeKey = usage.approvalScopeKey;
  const approved = scopeKey ? approvedUsageIncreases(usage.data).filter((bucket) =>
    !dismissedKeys.includes(gatewayApprovalKey(JSON.stringify([scopeKey, bucket.extensionMicroUsd]), bucket))) : [];
  if (!usage.active || usage.query.isError || !scopeKey || !approved.length) return null;
  const [first] = approved;
  return (
    <div role="status">
      <ComposerNoticeCard testId="gateway-usage-approved-notice" icon={<CheckCircle2 className="text-green-11" />}
        title={`You got ${formatGatewayMoney(first.extensionMicroUsd)} more ${gatewayPeriodLabels[first.timeframe].toLowerCase()}`}
        detail={<>{formatGatewayMoney(first.allowanceMicroUsd)} for {gatewayPeriodLabels[first.timeframe].toLowerCase()}, <GatewayResetTime value={first.resetAt} midSentence /></>}
        actions={<Button size="sm" variant="ghost" className="text-muted-foreground" aria-label="Dismiss usage increase approval" onClick={() => dismiss(approved.map((bucket) => gatewayApprovalKey(JSON.stringify([scopeKey, bucket.extensionMicroUsd]), bucket)))}>Dismiss</Button>} />
    </div>
  );
}

export function GatewayUsageMenuItem() {
  const navigate = useNavigate();
  const usage = useGatewayUsage(true);
  if (!usage.authorized) return null;
  const groups = usage.data ? gatewayUsageLimitGroups(usage.data) : [];
  const labelled = groups.some((group) => group.providerName !== null);
  return (
    <DropdownMenuItem data-testid="gateway-usage-menu-item" className="flex-col items-stretch gap-0.5" onClick={() => navigate(GATEWAY_USAGE_SETTINGS_PATH)}>
      <span className="flex items-center gap-2">
        <Gauge className="size-3.5" />
        <span className="flex-1">用量与额度</span>
        <ChevronRight className="size-3.5 text-muted-foreground" />
      </span>
      {usage.data && !groups.length ? <span className="ps-5.5 text-xs text-muted-foreground">暂无额度限制</span> : null}
      {groups.map((group) => (
        <span key={group.key} className={`flex flex-col gap-0.5 ${labelled ? "pt-1" : ""}`} data-testid={group.providerName === null ? "gateway-usage-menu-default" : "gateway-usage-menu-provider"}>
          {labelled ? <span className="truncate ps-5.5 text-xs font-medium text-foreground">{group.providerName ?? "默认额度"}</span> : null}
          {group.buckets.map((bucket) => (
            <span key={bucket.id} className="flex justify-between ps-5.5 text-xs">
              <span className="text-muted-foreground">{gatewayPeriodLabels[bucket.timeframe]}</span>
              <span className="tabular-nums text-foreground">{gatewayPercentLeft(bucket)}% 剩余</span>
            </span>
          ))}
        </span>
      ))}
    </DropdownMenuItem>
  );
}

function LimitRow({ bucket }: { bucket: GatewayUsageBucket }) {
  const left = gatewayPercentLeft(bucket);
  return (
    <div aria-label={`${gatewayPeriodLabels[bucket.timeframe]} usage`} className="flex flex-col gap-2 px-3.5 py-3">
      <div className="flex items-baseline justify-between text-[13px]">
        <span className="text-foreground">{gatewayPeriodLabels[bucket.timeframe]}（费用额度）</span>
        <span className="tabular-nums text-foreground">剩余 {left}%</span>
      </div>
      <div className="flex justify-between text-xs text-muted-foreground">
        <span>{exhausted(bucket) ? <>已用完 · <GatewayResetTime value={bucket.resetAt} /></> : <GatewayResetTime value={bucket.resetAt} />}</span>
        <span className="tabular-nums">剩余 {formatGatewayMoney(Math.max(0, bucket.allowanceMicroUsd - bucket.usedMicroUsd))} / 总计 {formatGatewayMoney(bucket.allowanceMicroUsd)}</span>
      </div>
      <Progress value={left} aria-label={`剩余 ${left}%`}
        className="gap-0 [&_[data-slot=progress-indicator]]:bg-foreground [&_[data-slot=progress-track]]:h-1" />
    </div>
  );
}

type HaozQuotaDetail = {
  dailyTokenLimit?: number | null;
  dailyTokensUsed?: number | null;
  monthlyTokenLimit?: number | null;
  monthlyTokensUsed?: number | null;
  dailyCostLimit?: number | null;
  dailyCostUsed?: number | null;
  monthlyCostLimit?: number | null;
  monthlyCostUsed?: number | null;
  rpmLimit?: number | null;
  blocked?: boolean | null;
  latestResetRequest?: {
    id: string;
    status: string;
    reason?: string;
    reviewNote?: string;
    createTime?: string;
    reviewedAt?: string;
  } | null;
};

function TokenLimitRow({ label, used, limit }: { label: string; used: number; limit: number }) {
  const safeUsed = Math.max(0, used);
  const safeLimit = Math.max(1, limit);
  const remaining = Math.max(0, safeLimit - safeUsed);
  const leftPercent = Math.max(0, Math.min(100, Math.round((remaining / safeLimit) * 100)));
  return (
    <div className="flex flex-col gap-2 px-3.5 py-3">
      <div className="flex items-baseline justify-between text-[13px]">
        <span className="font-medium text-foreground">{label}</span>
        <span className="tabular-nums text-foreground">剩余 {leftPercent}%</span>
      </div>
      <div className="flex justify-between text-xs text-muted-foreground">
        <span>{remaining === 0 ? "当前周期额度已用完" : "按自然周期自动重置"}</span>
        <span className="tabular-nums">
          已用 {safeUsed.toLocaleString()} / 上限 {safeLimit.toLocaleString()} Tokens
        </span>
      </div>
      <Progress
        value={leftPercent}
        aria-label={`${label} 剩余 ${leftPercent}%`}
        className="gap-0 [&_[data-slot=progress-indicator]]:bg-foreground [&_[data-slot=progress-track]]:h-1"
      />
    </div>
  );
}

function useHaozQuotaDetail(authorized: boolean) {
  const scope = useSyncExternalStore(subscribeGatewayUsageScope, readScope, readScope);
  const queryClient = useQueryClient();
  const baseUrl = (scope.apiBaseUrl || scope.baseUrl || "").replace(/\/+$/, "");
  const queryKey = ["haoz-quota-detail", scope.generation, scope.organizationId];

  const detailQuery = useQuery<HaozQuotaDetail | null>({
    queryKey,
    enabled: Boolean(authorized && baseUrl && scope.token),
    queryFn: async ({ signal }) => {
      const resp = await fetch(`${baseUrl}/v1/gateway/usage-limits/me`, {
        headers: { Authorization: `Bearer ${scope.token}` },
        signal,
      });
      if (!resp.ok) return null;
      return (await resp.json()) as HaozQuotaDetail;
    },
    staleTime: 5000,
    retry: false,
    refetchOnWindowFocus: "always",
  });

  const submitReset = useMutation({
    mutationFn: async (reason: string) => {
      const resp = await fetch(`${baseUrl}/v1/gateway/usage-limit-reset-requests`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${scope.token}`,
        },
        body: JSON.stringify({ reason }),
      });
      if (!resp.ok) {
        throw new Error("提交提额申请失败，请稍后重试");
      }
      return resp.json();
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey });
    },
  });

  return { detailQuery, submitReset, baseUrl };
}

function TechnicalDetails({ status, detail, baseUrl }: { status: GatewayUsageStatus; detail?: HaozQuotaDetail | null; baseUrl?: string }) {
  const { coverage } = status;
  const rows: [string, ReactNode][] = [];
  if (coverage.trackingStartedAt) rows.push(["开始计量时间", new Date(coverage.trackingStartedAt).toLocaleString()]);
  if (coverage.lastSettlementAt) rows.push(["最近入账时间", new Date(coverage.lastSettlementAt).toLocaleString()]);
  if (coverage.unpricedRequests > 0) rows.push(["未配置单价请求数", `${coverage.unpricedRequests} 次`]);
  if ((coverage.incompleteRequests ?? 0) > 0) rows.push(["仍在计量中的请求", String(coverage.incompleteRequests)]);
  if (typeof coverage.pendingRequests === "number" && coverage.pendingRequests > 0) rows.push(["等待入账请求数", String(coverage.pendingRequests)]);
  if (detail?.rpmLimit) rows.push(["每分钟请求限流 (RPM)", `${detail.rpmLimit} 次/分钟`]);
  if (baseUrl) rows.push(["企业网关地址", baseUrl]);
  rows.push(["进行中的对话", "对话结束后自动入账"]);
  return (
    <details className="group text-xs" data-testid="gateway-usage-technical-details">
      <summary className="flex w-fit cursor-pointer list-none items-center gap-1.5 text-muted-foreground [&::-webkit-details-marker]:hidden">
        <ChevronRight className="size-3.5 transition-transform duration-150 group-open:rotate-90 motion-reduce:transition-none" />技术明细
      </summary>
      <dl className="flex max-w-md flex-col gap-2 ps-5 pt-3">
        {rows.map(([label, value]) => (
          <div key={label} className="flex justify-between gap-4">
            <dt className="shrink-0 text-muted-foreground">{label}</dt>
            <dd className="truncate text-right text-foreground">{value}</dd>
          </div>
        ))}
      </dl>
    </details>
  );
}

export function GatewayUsageSettingsView({ onOpenAccount }: { onOpenAccount: () => void }) {
  const usage = useGatewayUsage(true, true);
  const { detailQuery, submitReset, baseUrl } = useHaozQuotaDetail(usage.authorized);
  const [askingManual, setAskingManual] = useState(false);
  const status = usage.data;
  const detail = detailQuery.data;
  const groups = status ? gatewayUsageLimitGroups(status) : [];
  const labelled = groups.some((group) => group.providerName !== null);

  const hasDailyToken = Boolean(detail?.dailyTokenLimit && detail.dailyTokenLimit > 0);
  const hasMonthlyToken = Boolean(detail?.monthlyTokenLimit && detail.monthlyTokenLimit > 0);
  const hasAnyLimit = groups.length > 0 || hasDailyToken || hasMonthlyToken;
  const latestReset = detail?.latestResetRequest ?? null;

  const content = !usage.authorized ? (
    <div className="flex flex-col items-start gap-3">
      <p className="text-[13px] text-muted-foreground">请先登录企业账号以查看你的用量与额度限制。</p>
      <Button size="sm" variant="outline" onClick={onOpenAccount}>前往账号设置</Button>
    </div>
  ) : usage.query.isPending ? (
    <div role="status" aria-label="正在加载用量限制" className="flex flex-col gap-3">
      <Skeleton className="h-4 w-32" />
      <Skeleton className="h-28 w-full rounded-xl" />
    </div>
  ) : !status ? (
    <div className="flex flex-col items-start gap-3" role="alert">
      <p className="text-[13px] text-muted-foreground">暂时无法加载用量信息，这不代表当前没有额度限制。</p>
      <Button size="sm" variant="outline" disabled={usage.query.isFetching} onClick={() => void usage.query.refetch()}>重试</Button>
    </div>
  ) : (
    <>
      {usage.query.isError ? (
        <p role="status" className="flex items-center gap-2 text-xs text-muted-foreground">
          刷新失败，当前展示最近一次同步的额度数据。
          <Button size="xs" variant="ghost" disabled={usage.query.isFetching} onClick={() => void usage.query.refetch()}>重试</Button>
        </p>
      ) : null}

      <UsageSettingsSection
        title="我的额度限制"
        detail={hasAnyLimit ? "由所属组织管理员统一配置，超过上限将暂停调用" : "当前组织暂未对你设置硬性上限"}
      >
        {!hasAnyLimit ? (
          <div className="flex items-center justify-between px-3.5 py-3 text-[13px]">
            <span className="text-foreground">暂无额度限制</span>
            {detail?.rpmLimit ? <span className="text-xs text-muted-foreground">限流 {detail.rpmLimit} 次/分</span> : null}
          </div>
        ) : (
          <>
            {hasDailyToken ? (
              <TokenLimitRow
                label="每日 Token 额度"
                used={detail?.dailyTokensUsed ?? 0}
                limit={detail?.dailyTokenLimit ?? 0}
              />
            ) : null}
            {hasMonthlyToken ? (
              <TokenLimitRow
                label="每月 Token 额度"
                used={detail?.monthlyTokensUsed ?? 0}
                limit={detail?.monthlyTokenLimit ?? 0}
              />
            ) : null}
            {groups.flatMap((group) => group.buckets).map((bucket) => (
              <LimitRow key={bucket.id} bucket={bucket} />
            ))}
          </>
        )}
      </UsageSettingsSection>

      <UsageSettingsSection title="申请提额 / 重置额度" detail="向组织管理员提交提额或周期计数清零申请，审批通过后立即生效">
        <div className="flex flex-col gap-3 px-3.5 py-3 text-[13px]">
          <div className="flex items-center justify-between gap-3">
            <div className="flex flex-col gap-0.5">
              {latestReset?.status === "pending" ? (
                <span className="flex items-center gap-1.5 font-medium text-foreground">
                  <Clock className="size-3.5" />已提交申请，等待管理员审批
                </span>
              ) : latestReset?.status === "approved" ? (
                <span className="flex items-center gap-1.5 font-medium text-foreground">
                  <CheckCircle2 className="size-3.5 text-green-600" />最近一次提额申请已通过
                </span>
              ) : latestReset?.status === "rejected" ? (
                <span className="text-muted-foreground">最近一次提额申请已被驳回，可重新发起</span>
              ) : (
                <span className="text-muted-foreground">如业务需要更高配额或已触发限额，可直接在此发起申请</span>
              )}
              {latestReset?.reviewNote ? (
                <span className="text-xs text-muted-foreground">审批备注：{latestReset.reviewNote}</span>
              ) : null}
            </div>
            {latestReset?.status !== "pending" && !askingManual ? (
              <Button size="sm" variant="outline" onClick={() => { submitReset.reset(); setAskingManual(true); }}>
                申请提额 / 重置
              </Button>
            ) : null}
          </div>
          {askingManual ? (
            <GatewayIncreaseForm
              pending={submitReset.isPending}
              error={submitReset.isError}
              onCancel={() => { submitReset.reset(); setAskingManual(false); }}
              onSubmit={(reason) => {
                submitReset.mutate(reason, {
                  onSuccess: () => {
                    setAskingManual(false);
                    void usage.query.refetch();
                  },
                });
              }}
            />
          ) : null}
        </div>
      </UsageSettingsSection>

      <TechnicalDetails status={status} detail={detail} baseUrl={baseUrl} />
    </>
  );
  return (
    <div data-testid="gateway-usage-settings" className="flex w-full max-w-3xl flex-col gap-8">
      {content}
      {usage.authorized ? <GatewayMemberUsageSections /> : null}
    </div>
  );
}
