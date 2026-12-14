import { useState, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { useSyncExternalStore } from "react";
import {
  gatewayMemberSeriesTotals,
  gatewayMemberUsageMetrics,
  gatewayModelCostComparison,
  type GatewayListedPrice,
} from "@openwork/types/den/gateway-member-usage";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { createDenClient, DenApiError } from "@/app/lib/den";
import { denDashboardUrl } from "@/app/lib/den-dashboard-links";
import { readGatewayUsageScope as readScope, subscribeGatewayUsageScope } from "@/app/lib/gateway-usage-scope";
import { usePlatform } from "@/react-app/kernel/platform";
import { useDenAuth } from "./den-auth-provider";
import { gatewayUsageQueryPrefix } from "./gateway-usage-state";

type CurrencyMode = "CNY" | "USD";
const USD_TO_CNY = 7.2;

export function UsageSettingsSection({
  title,
  detail,
  rightAction,
  children,
  testId,
}: {
  title: string;
  detail?: ReactNode;
  rightAction?: ReactNode;
  children: ReactNode;
  testId?: string;
}) {
  return (
    <section aria-label={title} data-testid={testId} className="flex flex-col gap-2.5">
      <div className="flex items-end justify-between gap-3">
        <div className="flex flex-col gap-0.5">
          <h2 className="text-[13px] font-semibold text-foreground">{title}</h2>
          {detail ? <p className="text-xs text-muted-foreground">{detail}</p> : null}
        </div>
        {rightAction ? <div className="shrink-0">{rightAction}</div> : null}
      </div>
      <div className="flex flex-col divide-y divide-border rounded-xl border border-border bg-background">{children}</div>
    </section>
  );
}

function useGatewayMemberUsage() {
  const auth = useDenAuth();
  const scope = useSyncExternalStore(subscribeGatewayUsageScope, readScope, readScope);
  const authorized = Boolean(
    auth.isSignedIn && scope.token && scope.organizationId && auth.verifiedIdentity?.organizationId === scope.organizationId,
  );
  const query = useQuery({
    queryKey: [...gatewayUsageQueryPrefix, "member-usage", scope.generation, scope.organizationId, auth.verifiedIdentity?.principalId ?? null],
    enabled: authorized,
    queryFn: async ({ signal }) => {
      const organizationId = scope.organizationId;
      if (!organizationId) throw new Error("请先登录并选择组织后再查看用量。");
      const client = createDenClient({ baseUrl: scope.baseUrl, apiBaseUrl: scope.apiBaseUrl, token: scope.token });
      const data = await client.getGatewayMemberUsage(organizationId).catch((error: unknown) => {
        if (error instanceof DenApiError && error.status === 404) return null;
        throw error;
      });
      signal.throwIfAborted();
      if (readScope() !== scope) throw new Error("当前登录组织已变更，请重新打开用量页面。");
      return data;
    },
    gcTime: 0,
    staleTime: 30_000,
    retry: false,
    refetchOnWindowFocus: "always",
  });
  return { query, authorized, baseUrl: scope.baseUrl };
}

function Row({ children, testId }: { children: ReactNode; testId?: string }) {
  return (
    <div data-testid={testId} className="flex items-center gap-3 px-3.5 py-2.5 text-[13px]">
      {children}
    </div>
  );
}

function Figure({ label, value, detail }: { label: string; value: string; detail?: string }) {
  return (
    <div className="flex min-w-0 flex-col gap-0.5 px-3.5 py-3">
      <span className="text-xs text-muted-foreground">{label}</span>
      <span className="truncate text-[15px] font-semibold tabular-nums text-foreground">{value}</span>
      {detail ? <span className="truncate text-xs text-muted-foreground">{detail}</span> : null}
    </div>
  );
}

function formatMoneyFromMicroUsd(microUsd: number, currency: CurrencyMode): string {
  const usd = microUsd / 1_000_000;
  if (currency === "CNY") {
    const cny = usd * USD_TO_CNY;
    return `¥${cny.toFixed(cny > 0 && cny < 0.01 ? 4 : 2)}`;
  }
  return `$${usd.toFixed(usd > 0 && usd < 0.01 ? 4 : 2)}`;
}

function priceLine(price: GatewayListedPrice, currency: CurrencyMode): string {
  const fmt = (usdValue: number) => {
    const amount = currency === "CNY" ? usdValue * USD_TO_CNY : usdValue;
    const symbol = currency === "CNY" ? "¥" : "$";
    return `${symbol}${amount.toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 4 })}`;
  };
  return `输入 ${fmt(price.input)} / 输出 ${fmt(price.output)}（每百万 Token）`;
}

/**
 * 轻量化纯 SVG 每日 Token 趋势柱状图（参考 DeepSeek 开放平台样式）
 */
function DailyTokenTrendChart({
  daily,
  currency,
}: {
  daily: Array<{ date: string; totalTokens: number; totalCostMicroUsd?: number }>;
  currency: CurrencyMode;
}) {
  if (!daily.length) return null;
  const recent = daily.slice(-14);
  const maxTokens = Math.max(...recent.map((d) => d.totalTokens), 1);
  const width = 640;
  const height = 148;
  const padL = 42;
  const padR = 14;
  const padT = 16;
  const padB = 26;
  const plotW = width - padL - padR;
  const plotH = height - padT - padB;
  const step = plotW / recent.length;
  const barW = Math.min(24, Math.max(8, step * 0.48));

  const formatAxis = (v: number) => (v >= 1000 ? `${Math.round(v / 1000)}k` : String(Math.round(v)));
  const shortDate = (iso: string) => (iso.length >= 10 ? iso.slice(5).replace("-", "/") : iso);

  return (
    <div className="px-3.5 py-3">
      <div className="mb-2 flex items-center justify-between text-xs text-muted-foreground">
        <span>每日 Token 消耗趋势（近 {recent.length} 天 · GMT+8）</span>
        <span>悬停柱体查看当日明细</span>
      </div>
      <div className="h-[148px] w-full">
        <svg viewBox={`0 0 ${width} ${height}`} className="h-full w-full">
          {[0, 0.5, 1].map((ratio) => {
            const y = padT + plotH * ratio;
            const val = maxTokens * (1 - ratio);
            return (
              <g key={ratio}>
                <line x1={padL} y1={y} x2={width - padR} y2={y} stroke="currentColor" strokeOpacity="0.1" strokeWidth="1" />
                <text x={padL - 8} y={y + 4} textAnchor="end" fontSize="10" fill="currentColor" opacity="0.55">
                  {formatAxis(val)}
                </text>
              </g>
            );
          })}
          {recent.map((day, idx) => {
            const barH = day.totalTokens > 0 ? Math.max(5, (day.totalTokens / maxTokens) * plotH) : 0;
            const x = padL + step * idx + (step - barW) / 2;
            const y = padT + plotH - barH;
            const showTick = idx === 0 || idx === recent.length - 1 || idx === Math.floor(recent.length / 2);
            return (
              <g key={day.date}>
                {barH > 0 ? (
                  <rect x={x} y={y} width={barW} height={barH} rx="3.5" fill="#2563EB" className="transition-opacity hover:opacity-80">
                    <title>
                      {`${day.date}\nTokens: ${day.totalTokens.toLocaleString()}\n估算费用: ${formatMoneyFromMicroUsd(
                        day.totalCostMicroUsd ?? 0,
                        currency,
                      )}`}
                    </title>
                  </rect>
                ) : (
                  <rect x={x} y={padT + plotH - 2} width={barW} height={2} rx="1" fill="currentColor" opacity="0.12">
                    <title>{`${day.date}\n暂无调用`}</title>
                  </rect>
                )}
                {showTick ? (
                  <text x={x + barW / 2} y={height - 6} textAnchor="middle" fontSize="10" fill="currentColor" opacity="0.6">
                    {shortDate(day.date)}
                  </text>
                ) : null}
              </g>
            );
          })}
        </svg>
      </div>
    </div>
  );
}

export function GatewayMemberUsageSections() {
  const platform = usePlatform();
  const [currency, setCurrency] = useState<CurrencyMode>("CNY");
  const { query, authorized, baseUrl } = useGatewayMemberUsage();
  if (!authorized || query.data === null) return null;

  const openWeb = (
    <Button size="xs" variant="ghost" className="text-muted-foreground" onClick={() => platform.openLink(denDashboardUrl(baseUrl, "myUsage"))}>
      在网页端查看我的用量
    </Button>
  );

  const currencySwitcher = (
    <div className="inline-flex rounded-lg border border-border bg-muted/40 p-0.5 text-[11px]">
      {(["CNY", "USD"] as const).map((item) => (
        <button
          key={item}
          type="button"
          onClick={() => setCurrency(item)}
          className={`rounded-md px-2 py-0.5 font-medium transition-colors ${
            currency === item ? "bg-background text-foreground shadow-xs" : "text-muted-foreground hover:text-foreground"
          }`}
        >
          {item === "CNY" ? "¥ CNY" : "$ USD"}
        </button>
      ))}
    </div>
  );

  if (query.isPending) {
    return (
      <div role="status" aria-label="正在加载用量数据" className="flex flex-col gap-3" data-testid="gateway-member-usage-loading">
        <Skeleton className="h-4 w-32" />
        <Skeleton className="h-24 w-full rounded-xl" />
      </div>
    );
  }

  if (!query.data) {
    return (
      <UsageSettingsSection title="近 30 天用量" testId="gateway-member-usage">
        <div role="alert" className="flex items-center justify-between gap-3 px-3.5 py-3 text-[13px]">
          <span className="text-muted-foreground">暂时无法加载用量记录。</span>
          <Button size="sm" variant="outline" disabled={query.isFetching} onClick={() => void query.refetch()}>
            重试
          </Button>
        </div>
      </UsageSettingsSection>
    );
  }

  const { usage } = query.data;
  const metrics = gatewayMemberUsageMetrics(usage);
  const totals = gatewayMemberSeriesTotals(usage);
  const comparison = gatewayModelCostComparison(query.data);
  const measured = comparison.mix.measuredRequests;

  return (
    <>
      <UsageSettingsSection
        title="近 30 天用量"
        detail={`统计周期（GMT+8）：${usage.from} 至 ${usage.to}`}
        rightAction={currencySwitcher}
        testId="gateway-member-usage"
      >
        <div className="grid grid-cols-2 divide-x divide-border sm:grid-cols-4" data-testid="gateway-member-usage-metrics">
          <Figure
            label={`估算费用 (${currency})`}
            value={metrics.spendMicroUsd === null ? "未知" : formatMoneyFromMicroUsd(metrics.spendMicroUsd, currency)}
            detail={metrics.unpricedRequests ? `${metrics.unpricedRequests.toLocaleString()} 次调用未配置单价` : "按模型目录单价核算"}
          />
          <Figure label="请求次数" value={metrics.requests === null ? "—" : metrics.requests.toLocaleString()} detail="API 调用总数" />
          <Figure label="Token 总量" value={metrics.tokens.toLocaleString()} detail="输入 + 输出" />
          <Figure label="最常用模型" value={metrics.topModel?.label ?? "暂无"} detail="可读模型名称" />
        </div>

        <DailyTokenTrendChart daily={usage.daily ?? []} currency={currency} />

        {totals.map((row) => (
          <Row key={row.id} testId="gateway-member-usage-model">
            <span className="min-w-0 flex-1 truncate font-medium text-foreground">{row.label}</span>
            <span className="hidden text-xs tabular-nums text-muted-foreground sm:inline">{row.tokens.toLocaleString()} tokens</span>
            <span className="w-24 text-right font-medium tabular-nums text-foreground">
              {row.unpriced && !row.costMicroUsd ? "未配置单价" : formatMoneyFromMicroUsd(row.costMicroUsd, currency)}
            </span>
          </Row>
        ))}
        {!totals.length ? (
          <Row>
            <span className="text-muted-foreground">近 30 天暂无 AI 网关调用记录。</span>
          </Row>
        ) : null}
      </UsageSettingsSection>

      <UsageSettingsSection
        title="当前可用模型与参考单价"
        testId="gateway-member-usage-catalog"
        detail={measured ? `按当前标价折算你近 30 天用量在各模型上的估算费用（${currency}）` : "所属组织开放给你的模型与参考单价"}
      >
        {comparison.rows.map((row) => (
          <Row key={`${row.model.providerName}:${row.model.seriesId}`} testId="gateway-member-usage-catalog-row">
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="flex items-center gap-2">
                <span className="truncate font-medium text-foreground">{row.model.name}</span>
                {row.inUse ? <Badge variant="secondary">当前使用</Badge> : null}
              </span>
              <span className="truncate text-xs text-muted-foreground">
                {row.model.providerName}
                {row.model.price ? ` · ${priceLine(row.model.price, currency)}` : ""}
              </span>
            </span>
            <span className="shrink-0 text-right tabular-nums">
              {row.estimateMicroUsd === null ? (
                <span className="text-xs text-muted-foreground">未配置单价</span>
              ) : measured ? (
                <span className="font-medium text-foreground">{formatMoneyFromMicroUsd(row.estimateMicroUsd, currency)}</span>
              ) : null}
            </span>
          </Row>
        ))}
        {!comparison.rows.length ? (
          <Row>
            <span className="text-muted-foreground">组织暂未向你开放 AI 网关模型。</span>
          </Row>
        ) : null}
      </UsageSettingsSection>
      <div className="-mt-4 flex justify-start">{openWeb}</div>
    </>
  );
}
