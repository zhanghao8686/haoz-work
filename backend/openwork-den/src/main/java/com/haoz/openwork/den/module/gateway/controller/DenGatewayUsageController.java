package com.haoz.openwork.den.module.gateway.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogFacade;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetRequestForm;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetReviewForm;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageLimitsVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageSummaryVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwResetRequestVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwUsageRecordVO;
import com.haoz.openwork.gateway.module.usage.service.GwUsageMeteringService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 员工个人 AI 网关用量查询、额度状态查看与提额申请审批接口（同时兼容客户端 Zod 契约与内部字段）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/v1/gateway")
@RequiredArgsConstructor
public class DenGatewayUsageController {

    private static final BigDecimal MICRO_USD = new BigDecimal("1000000");

    private final GwUsageMeteringService meteringService;
    private final GwCatalogFacade catalogFacade;

    /**
     * 查询当前员工的日/月额度上限与实时已用进度（对齐客户端 GatewayUsageStatus 契约）。
     */
    @GetMapping("/usage-limits/me")
    public Map<String, Object> getMyUsageLimits() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        GwMyUsageLimitsVO limits = meteringService.getMyUsageLimits(ctx.getOrganizationId(), ctx.getUserId());
        GwUsageMeteringService.UsageCoverageStats coverageStats =
                meteringService.getUsageCoverageStats(ctx.getOrganizationId(), ctx.getUserId());
        String latestResetStatus = coverageStats.latestResetRequest() != null
                ? mapClientResetStatus(coverageStats.latestResetRequest().getStatus())
                : null;

        List<Map<String, Object>> buckets = new ArrayList<>();
        boolean blocked = false;
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);

        if (limits.getDailyCostLimit() != null && limits.getDailyCostLimit().compareTo(BigDecimal.ZERO) > 0) {
            long allowance = toMicroUsd(limits.getDailyCostLimit());
            long used = toMicroUsd(limits.getDailyCostUsed());
            long remaining = Math.max(0L, allowance - used);
            if (used >= allowance) {
                blocked = true;
            }
            buckets.add(buildBucket(
                    "bkt_day", "day", "pol_daily", "每日费用额度",
                    allowance, used, remaining,
                    todayUtc.plusDays(1).atTime(LocalTime.of(5, 0)).toInstant(ZoneOffset.UTC).toString(),
                    latestResetStatus));
        }
        if (limits.getMonthlyCostLimit() != null && limits.getMonthlyCostLimit().compareTo(BigDecimal.ZERO) > 0) {
            long allowance = toMicroUsd(limits.getMonthlyCostLimit());
            long used = toMicroUsd(limits.getMonthlyCostUsed());
            long remaining = Math.max(0L, allowance - used);
            if (used >= allowance) {
                blocked = true;
            }
            buckets.add(buildBucket(
                    "bkt_month", "month", "pol_monthly", "每月费用额度",
                    allowance, used, remaining,
                    todayUtc.withDayOfMonth(1).plusMonths(1).atTime(LocalTime.of(5, 0)).toInstant(ZoneOffset.UTC).toString(),
                    latestResetStatus));
        }

        boolean hasAnyLimit = !buckets.isEmpty()
                || (limits.getDailyTokenLimit() != null && limits.getDailyTokenLimit() > 0)
                || (limits.getMonthlyTokenLimit() != null && limits.getMonthlyTokenLimit() > 0);
        String state = !hasAnyLimit ? "unlimited" : (blocked || Boolean.TRUE.equals(limits.getBlocked()) ? "blocked" : "within_limit");

        Map<String, Object> coverage = new LinkedHashMap<>();
        coverage.put("complete", coverageStats.unpricedRequests() == 0);
        coverage.put("unpricedRequests", coverageStats.unpricedRequests());
        coverage.put("pendingRequests", 0);
        coverage.put("incompleteRequests", 0);
        if (coverageStats.trackingStartedAt() != null) {
            coverage.put("trackingStartedAt", coverageStats.trackingStartedAt());
        }
        if (coverageStats.lastSettlementAt() != null) {
            coverage.put("lastSettlementAt", coverageStats.lastSettlementAt());
        }

        Map<String, Object> res = new LinkedHashMap<>();
        // 客户端 GatewayUsageStatus 必填字段
        res.put("serverTime", Instant.now().toString());
        res.put("organizationId", ctx.getOrganizationId());
        res.put("memberId", ctx.getUserId());
        res.put("state", state);
        res.put("coverage", coverage);
        res.put("buckets", buckets);
        res.put("providers", List.of());

        // 保留并扩展 Token 限额、RPM 与最新提额申请状态字段
        res.put("userId", limits.getUserId());
        res.put("dailyTokenLimit", limits.getDailyTokenLimit());
        res.put("dailyTokensUsed", limits.getDailyTokensUsed());
        res.put("monthlyTokenLimit", limits.getMonthlyTokenLimit());
        res.put("monthlyTokensUsed", limits.getMonthlyTokensUsed());
        res.put("dailyCostLimit", limits.getDailyCostLimit());
        res.put("dailyCostUsed", limits.getDailyCostUsed());
        res.put("monthlyCostLimit", limits.getMonthlyCostLimit());
        res.put("monthlyCostUsed", limits.getMonthlyCostUsed());
        res.put("rpmLimit", limits.getRpmLimit());
        res.put("blocked", limits.getBlocked());
        res.put("latestResetRequest", coverageStats.latestResetRequest());
        return res;
    }

    /**
     * 查询当前员工近 N 天的 Token 消耗汇总与调用明细（对齐客户端 GatewayMemberUsageResponse 契约）。
     */
    @GetMapping("/usage/me")
    public Map<String, Object> getMyUsage(@RequestParam(value = "days", defaultValue = "30") int days) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        int safeDays = Math.max(1, Math.min(days, 366));
        GwMyUsageSummaryVO summary = meteringService.getMyUsageSummary(ctx.getOrganizationId(), ctx.getUserId(), safeDays);

        LocalDate toDate = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        LocalDate fromDate = toDate.minusDays(safeDays - 1L);

        Map<String, String> seriesLabels = new LinkedHashMap<>();
        Map<String, long[]> mixBySeries = new LinkedHashMap<>();
        Map<String, Map<String, Long>> dailyTokensByModel = new LinkedHashMap<>();
        Map<String, Map<String, Long>> dailyCostByModel = new LinkedHashMap<>();
        for (int i = 0; i < safeDays; i++) {
            String d = fromDate.plusDays(i).toString();
            dailyTokensByModel.put(d, new LinkedHashMap<>());
            dailyCostByModel.put(d, new LinkedHashMap<>());
        }

        if (summary.getRecords() != null) {
            for (GwUsageRecordVO log : summary.getRecords()) {
                String readableLabel = log.getModelDisplayName() != null && !log.getModelDisplayName().isBlank()
                        ? log.getModelDisplayName()
                        : (log.getUpstreamModelName() != null && !log.getUpstreamModelName().isBlank()
                            ? log.getUpstreamModelName()
                            : (log.getGatewayModelId() != null && !log.getGatewayModelId().isBlank()
                                ? log.getGatewayModelId() : "unknown"));
                String modelKey = readableLabel;
                seriesLabels.putIfAbsent(modelKey, readableLabel);

                long prompt = log.getPromptTokens() != null ? log.getPromptTokens() : 0L;
                long completion = log.getCompletionTokens() != null ? log.getCompletionTokens() : 0L;
                long cacheRead = log.getCacheReadTokens() != null ? log.getCacheReadTokens() : 0L;
                long costMicro = toMicroUsd(log.getEstimatedCost());
                long[] mix = mixBySeries.computeIfAbsent(modelKey, k -> new long[4]);
                mix[0] += 1;
                mix[1] += Math.max(0L, prompt - cacheRead);
                mix[2] += completion;
                mix[3] += cacheRead;

                String dateKey = log.getCreateTime() != null
                        ? log.getCreateTime().toLocalDate().toString()
                        : toDate.toString();
                dailyTokensByModel.computeIfAbsent(dateKey, k -> new LinkedHashMap<>())
                        .merge(modelKey, prompt + completion, Long::sum);
                dailyCostByModel.computeIfAbsent(dateKey, k -> new LinkedHashMap<>())
                        .merge(modelKey, costMicro, Long::sum);
            }
        }

        List<Map<String, Object>> series = seriesLabels.entrySet().stream()
                .map(e -> Map.<String, Object>of("id", e.getKey(), "label", e.getValue()))
                .toList();

        List<Map<String, Object>> daily = new ArrayList<>();
        for (Map.Entry<String, Map<String, Long>> entry : dailyTokensByModel.entrySet()) {
            String dateKey = entry.getKey();
            Map<String, Long> tokenVals = entry.getValue();
            Map<String, Long> costVals = dailyCostByModel.getOrDefault(dateKey, Map.of());
            long dayTotalTokens = tokenVals.values().stream().mapToLong(Long::longValue).sum();
            long dayTotalCost = costVals.values().stream().mapToLong(Long::longValue).sum();
            Map<String, Object> dayRow = new LinkedHashMap<>();
            dayRow.put("date", dateKey);
            dayRow.put("totalTokens", dayTotalTokens);
            dayRow.put("values", tokenVals);
            dayRow.put("totalCostMicroUsd", dayTotalCost);
            dayRow.put("costValues", costVals);
            daily.add(dayRow);
        }

        List<Map<String, Object>> tokenMix = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : mixBySeries.entrySet()) {
            long[] m = entry.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seriesId", entry.getKey());
            row.put("measuredRequests", m[0]);
            row.put("uncachedInputTokens", m[1]);
            row.put("outputTokens", m[2]);
            row.put("cacheReadTokens", m[3]);
            row.put("cacheWriteTokens", 0L);
            tokenMix.add(row);
        }

        List<Map<String, Object>> models = new ArrayList<>();
        for (GwUpstreamProviderVO p : catalogFacade.listOrgProviders(ctx.getOrganizationId(), true)) {
            if (p.getModels() == null) {
                continue;
            }
            for (GwModelCatalogVO m : p.getModels()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", m.getGatewayModelId());
                item.put("name", m.getDisplayName() != null ? m.getDisplayName() : m.getGatewayModelId());
                item.put("providerName", p.getName());
                item.put("providerId", p.getId());
                item.put("upstreamModelId", m.getUpstreamModelName());
                item.put("seriesId", m.getGatewayModelId());
                Map<String, Object> price = new LinkedHashMap<>();
                price.put("input", m.getInputPricePerMillion() != null ? m.getInputPricePerMillion().doubleValue() : 0.0);
                price.put("output", m.getOutputPricePerMillion() != null ? m.getOutputPricePerMillion().doubleValue() : 0.0);
                price.put("cacheRead", null);
                price.put("cacheWrite", null);
                price.put("contextTiers", List.of());
                item.put("price", price);
                models.add(item);
            }
        }

        long totalTokens = (summary.getTotalPromptTokens() != null ? summary.getTotalPromptTokens() : 0L)
                + (summary.getTotalCompletionTokens() != null ? summary.getTotalCompletionTokens() : 0L);
        Map<String, Object> usageReport = new LinkedHashMap<>();
        usageReport.put("groupBy", "model");
        usageReport.put("days", safeDays);
        usageReport.put("from", fromDate.toString());
        usageReport.put("to", toDate.toString());
        // 客户端 @openwork/types Zod Schema 强校验 timezone === "UTC"
        usageReport.put("timezone", "UTC");
        usageReport.put("requestCount", summary.getTotalRequests() != null ? summary.getTotalRequests() : 0L);
        usageReport.put("totalTokens", totalTokens);
        usageReport.put("unreportedRequests", 0);
        usageReport.put("totalCostMicroUsd", toMicroUsd(summary.getTotalEstimatedCost()));
        usageReport.put("unpricedRequests", 0);
        usageReport.put("series", series);
        usageReport.put("daily", daily);
        usageReport.put("filterOptions", series);

        Map<String, Object> res = new LinkedHashMap<>();
        // 客户端 GatewayMemberUsageResponse 必填字段
        res.put("usage", usageReport);
        res.put("tokenMix", tokenMix);
        res.put("models", models);

        // 保留原有兼容字段
        res.put("days", summary.getDays());
        res.put("totalRequests", summary.getTotalRequests());
        res.put("totalPromptTokens", summary.getTotalPromptTokens());
        res.put("totalCompletionTokens", summary.getTotalCompletionTokens());
        res.put("totalCacheReadTokens", summary.getTotalCacheReadTokens());
        res.put("totalTokens", summary.getTotalTokens());
        res.put("totalEstimatedCost", summary.getTotalEstimatedCost());
        res.put("avgLatencyMs", summary.getAvgLatencyMs());
        res.put("successRate", summary.getSuccessRate());
        res.put("dailySeries", summary.getDailySeries());
        res.put("modelSeries", summary.getModelSeries());
        res.put("records", summary.getRecords());
        return res;
    }

    /**
     * 员工在额度用完时提交重置或提额申请。
     */
    @PostMapping("/usage-limit-reset-requests")
    public GwResetRequestVO submitResetRequest(@RequestBody(required = false) GwResetRequestForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        String reason = form != null ? form.getReason() : null;
        return meteringService.submitResetRequest(ctx.getOrganizationId(), ctx.getUserId(), reason);
    }

    /**
     * 组织管理员审批员工的提额/重置申请（审批通过后立即清零周期计数并恢复放行）。
     */
    @PostMapping("/usage-limit-reset-requests/{id}/review")
    public GwResetRequestVO reviewResetRequest(
            @PathVariable("id") String requestId,
            @RequestBody(required = false) GwResetReviewForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可审批提额申请");
        }
        return meteringService.reviewResetRequest(ctx.getOrganizationId(), requestId, ctx.getUserId(), form);
    }

    private Map<String, Object> buildBucket(
            String id,
            String timeframe,
            String policyId,
            String policyName,
            long allowance,
            long used,
            long remaining,
            String resetAt,
            String resetRequestStatus) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("id", id);
        b.put("timeframe", timeframe);
        b.put("policyId", policyId);
        b.put("policyName", policyName);
        b.put("baseAllowanceMicroUsd", allowance);
        b.put("extensionMicroUsd", 0L);
        b.put("allowanceMicroUsd", allowance);
        b.put("usedMicroUsd", used);
        b.put("remainingMicroUsd", remaining);
        b.put("resetAt", resetAt);
        b.put("hardLimit", true);
        b.put("allowRequestReset", true);
        b.put("canRequestReset", !"pending".equals(resetRequestStatus));
        b.put("resetRequestStatus", resetRequestStatus);
        b.put("providerId", null);
        return b;
    }

    private String mapClientResetStatus(String dbStatus) {
        if ("rejected".equalsIgnoreCase(dbStatus)) {
            return "denied";
        }
        return dbStatus;
    }

    private long toMicroUsd(BigDecimal usd) {
        if (usd == null || usd.compareTo(BigDecimal.ZERO) <= 0) {
            return 0L;
        }
        return usd.multiply(MICRO_USD).longValue();
    }
}

