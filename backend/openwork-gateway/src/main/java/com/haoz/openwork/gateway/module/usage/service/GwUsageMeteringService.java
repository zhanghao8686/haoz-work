package com.haoz.openwork.gateway.module.usage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogFacade;
import com.haoz.openwork.gateway.module.proxy.service.GwUsageRecorder;
import com.haoz.openwork.gateway.module.quota.domain.entity.GwUsageLimitPolicyEntity;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.haoz.openwork.gateway.module.usage.dao.GwUsageLogDao;
import com.haoz.openwork.gateway.module.usage.dao.GwUsageResetRequestDao;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageLogEntity;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageResetRequestEntity;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetReviewForm;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwDailyUsageVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwModelUsageVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageLimitsVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageSummaryVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwResetRequestVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwUsageRecordVO;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AI 网关异步幂等 Token 计量落库、成员用量查询与提额审批核心服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GwUsageMeteringService implements GwUsageRecorder {

    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000L);
    private static final ZoneId GMT8 = ZoneId.of("Asia/Shanghai");

    private final GwUsageLogDao usageLogDao;
    private final GwUsageResetRequestDao resetRequestDao;
    private final GwQuotaGuardService quotaGuardService;
    private final GwCatalogFacade catalogFacade;

    private final ExecutorService meteringExecutor = Executors.newFixedThreadPool(2);

    @PreDestroy
    public void shutdown() {
        meteringExecutor.shutdown();
    }

    /**
     * 异步写入一条推理计量记录（不阻塞流式响应收尾）。
     */
    @Override
    public void recordAsync(UsageEvent event) {
        meteringExecutor.submit(() -> {
            try {
                recordSync(event);
            } catch (Exception ex) {
                log.error("Async metering failed for requestId={}", event.requestId(), ex);
            }
        });
    }

    /**
     * 幂等落库并同步累加 Redis 周期计数（同 request_id 重复投递返回 false 且不重复累加）。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean recordSync(UsageEvent event) {
        if (!StringUtils.hasText(event.apiKeyId())) {
            throw new IllegalArgumentException("外部网关调用必须关联已认证的密钥 ID");
        }
        BigDecimal estimatedCost = calculateCost(
                event.promptTokens(), event.completionTokens(),
                event.inputPricePerMillion(), event.outputPricePerMillion());

        GwUsageLogEntity entity = new GwUsageLogEntity();
        entity.setRequestId(event.requestId());
        entity.setOrganizationId(event.organizationId());
        entity.setUserId(event.userId());
        entity.setApiKeyId(event.apiKeyId());
        entity.setProviderId(event.providerId());
        entity.setGatewayModelId(event.gatewayModelId());
        entity.setUpstreamModelName(event.upstreamModelName());
        entity.setHttpStatus((short) event.httpStatus());
        entity.setPromptTokens(Math.max(0, event.promptTokens()));
        entity.setCompletionTokens(Math.max(0, event.completionTokens()));
        entity.setCacheReadTokens(Math.max(0, event.cacheReadTokens()));
        entity.setEstimatedCost(estimatedCost);
        entity.setLatencyMs(Math.max(0, event.latencyMs()));
        entity.setTtftMs(event.ttftMs());
        entity.setCreateTime(LocalDateTime.now());

        int inserted = usageLogDao.insertIdempotent(entity);
        if (inserted == 1) {
            long totalTokens = (long) entity.getPromptTokens() + entity.getCompletionTokens();
            quotaGuardService.addUsageCounters(event.organizationId(), event.userId(), totalTokens, estimatedCost);
            return true;
        }
        return false;
    }

    /**
     * 查询员工当前生效的日/月额度与实时已用进度。
     */
    public GwMyUsageLimitsVO getMyUsageLimits(String organizationId, String userId) {
        GwUsageLimitPolicyEntity policy = quotaGuardService.findEffectivePolicy(organizationId, userId);
        GwQuotaGuardService.UsageCounters counters = quotaGuardService.getCurrentCounters(organizationId, userId);

        boolean blocked = false;
        if (policy != null) {
            if (policy.getDailyTokenLimit() != null && counters.dailyTokens() >= policy.getDailyTokenLimit()) {
                blocked = true;
            }
            if (policy.getMonthlyTokenLimit() != null && counters.monthlyTokens() >= policy.getMonthlyTokenLimit()) {
                blocked = true;
            }
            if (policy.getDailyCostLimit() != null && counters.dailyCost().compareTo(policy.getDailyCostLimit()) >= 0) {
                blocked = true;
            }
            if (policy.getMonthlyCostLimit() != null && counters.monthlyCost().compareTo(policy.getMonthlyCostLimit()) >= 0) {
                blocked = true;
            }
        }

        return GwMyUsageLimitsVO.builder()
                .organizationId(organizationId)
                .userId(userId)
                .dailyTokenLimit(policy != null ? policy.getDailyTokenLimit() : null)
                .dailyTokensUsed(counters.dailyTokens())
                .monthlyTokenLimit(policy != null ? policy.getMonthlyTokenLimit() : null)
                .monthlyTokensUsed(counters.monthlyTokens())
                .dailyCostLimit(policy != null ? policy.getDailyCostLimit() : null)
                .dailyCostUsed(counters.dailyCost())
                .monthlyCostLimit(policy != null ? policy.getMonthlyCostLimit() : null)
                .monthlyCostUsed(counters.monthlyCost())
                .rpmLimit(policy != null && policy.getRpmLimit() != null ? policy.getRpmLimit() : 60)
                .blocked(blocked)
                .build();
    }

    /**
     * 查询员工近 N 天的用量汇总与明细（默认 7 天，最多 90 天）。
     */
    public GwMyUsageSummaryVO getMyUsageSummary(String organizationId, String userId, int days) {
        return queryUsageSummary(organizationId, userId, days);
    }

    /**
     * 查询整个组织近 N 天的用量汇总与明细（供运营后台看板使用）。
     */
    public GwMyUsageSummaryVO getOrgUsageSummary(String organizationId, int days) {
        return queryUsageSummary(organizationId, null, days);
    }

    /**
     * 查询成员的计量覆盖详情与最新提额申请（用于客户端「技术明细」与「提额状态」展示）。
     */
    public UsageCoverageStats getUsageCoverageStats(String organizationId, String userId) {
        LambdaQueryWrapper<GwUsageLogEntity> wrapper = new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getOrganizationId, organizationId)
                .orderByAsc(GwUsageLogEntity::getCreateTime);
        if (StringUtils.hasText(userId)) {
            wrapper.eq(GwUsageLogEntity::getUserId, userId);
        }
        List<GwUsageLogEntity> logs = usageLogDao.selectList(wrapper);

        String trackingStartedAt = null;
        String lastSettlementAt = null;
        int unpricedRequests = 0;
        if (!logs.isEmpty()) {
            LocalDateTime first = logs.get(0).getCreateTime();
            LocalDateTime last = logs.get(logs.size() - 1).getCreateTime();
            if (first != null) {
                trackingStartedAt = first.atZone(GMT8).toInstant().toString();
            }
            if (last != null) {
                lastSettlementAt = last.atZone(GMT8).toInstant().toString();
            }
            for (GwUsageLogEntity item : logs) {
                if (item.getEstimatedCost() == null || item.getEstimatedCost().compareTo(BigDecimal.ZERO) <= 0) {
                    unpricedRequests++;
                }
            }
        }

        LambdaQueryWrapper<GwUsageResetRequestEntity> resetWrapper = new LambdaQueryWrapper<GwUsageResetRequestEntity>()
                .eq(GwUsageResetRequestEntity::getOrganizationId, organizationId)
                .orderByDesc(GwUsageResetRequestEntity::getCreateTime)
                .last("LIMIT 1");
        if (StringUtils.hasText(userId)) {
            resetWrapper.eq(GwUsageResetRequestEntity::getUserId, userId);
        }
        List<GwUsageResetRequestEntity> resetList = resetRequestDao.selectList(resetWrapper);
        GwResetRequestVO latestReset = resetList.isEmpty() ? null : toResetVO(resetList.get(0));

        return new UsageCoverageStats(trackingStartedAt, lastSettlementAt, unpricedRequests, latestReset);
    }

    public record UsageCoverageStats(
            String trackingStartedAt,
            String lastSettlementAt,
            int unpricedRequests,
            GwResetRequestVO latestResetRequest) {
    }

    /**
     * 查询指定组织的提额/重置申请列表（可按状态筛选，按时间倒序）。
     */
    public List<GwResetRequestVO> listOrgResetRequests(String organizationId, String status) {
        LambdaQueryWrapper<GwUsageResetRequestEntity> wrapper = new LambdaQueryWrapper<GwUsageResetRequestEntity>()
                .eq(GwUsageResetRequestEntity::getOrganizationId, organizationId)
                .orderByDesc(GwUsageResetRequestEntity::getCreateTime);
        if (StringUtils.hasText(status)) {
            wrapper.eq(GwUsageResetRequestEntity::getStatus, status.trim().toLowerCase());
        }
        return resetRequestDao.selectList(wrapper).stream().map(this::toResetVO).toList();
    }

    private GwMyUsageSummaryVO queryUsageSummary(String organizationId, String userId, int days) {
        int safeDays = Math.max(1, Math.min(days, 90));
        LocalDate today = LocalDate.now(GMT8);
        LocalDate startDate = today.minusDays(safeDays - 1L);
        LocalDateTime since = startDate.atStartOfDay();

        LambdaQueryWrapper<GwUsageLogEntity> wrapper = new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getOrganizationId, organizationId)
                .ge(GwUsageLogEntity::getCreateTime, since)
                .orderByDesc(GwUsageLogEntity::getCreateTime);
        if (StringUtils.hasText(userId)) {
            wrapper.eq(GwUsageLogEntity::getUserId, userId);
        }
        List<GwUsageLogEntity> logs = usageLogDao.selectList(wrapper);

        // 预加载组织模型目录，将内部 gwm_* wire ID 解析为人类可读的模型名与提供商名
        Map<String, String> modelDisplayByGatewayId = new HashMap<>();
        Map<String, String> providerNameByGatewayId = new HashMap<>();
        Map<String, String> providerNameById = new HashMap<>();
        try {
            List<GwUpstreamProviderVO> providers = catalogFacade.listOrgProviders(organizationId, false);
            if (providers != null) {
                for (GwUpstreamProviderVO p : providers) {
                    if (p.getId() != null && p.getName() != null) {
                        providerNameById.put(p.getId(), p.getName());
                    }
                    if (p.getModels() != null) {
                        for (GwModelCatalogVO m : p.getModels()) {
                            String readable = StringUtils.hasText(m.getDisplayName())
                                    ? m.getDisplayName()
                                    : (StringUtils.hasText(m.getUpstreamModelName()) ? m.getUpstreamModelName() : m.getGatewayModelId());
                            if (m.getGatewayModelId() != null) {
                                modelDisplayByGatewayId.put(m.getGatewayModelId(), readable);
                                if (p.getName() != null) {
                                    providerNameByGatewayId.put(m.getGatewayModelId(), p.getName());
                                }
                            }
                            if (m.getId() != null) {
                                modelDisplayByGatewayId.put(m.getId(), readable);
                                if (p.getName() != null) {
                                    providerNameByGatewayId.put(m.getId(), p.getName());
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to resolve catalog names for org={}: {}", organizationId, ex.getMessage());
        }

        // 初始化连续日期桶（GMT+8），保证空天也有 0 值节点
        List<String> dateAxis = new ArrayList<>(safeDays);
        Map<String, DailyBucket> totalDailyMap = new LinkedHashMap<>();
        for (int i = 0; i < safeDays; i++) {
            String d = startDate.plusDays(i).toString();
            dateAxis.add(d);
            totalDailyMap.put(d, new DailyBucket(d));
        }

        Map<String, ModelBucket> modelBucketMap = new LinkedHashMap<>();

        long totalPrompt = 0;
        long totalCompletion = 0;
        long totalCacheRead = 0;
        long totalLatency = 0;
        long successCount = 0;
        BigDecimal totalCost = BigDecimal.ZERO;

        List<GwUsageRecordVO> records = new ArrayList<>(Math.min(logs.size(), 100));

        for (GwUsageLogEntity logItem : logs) {
            int prompt = logItem.getPromptTokens() != null ? logItem.getPromptTokens() : 0;
            int completion = logItem.getCompletionTokens() != null ? logItem.getCompletionTokens() : 0;
            int cacheRead = logItem.getCacheReadTokens() != null ? logItem.getCacheReadTokens() : 0;
            int latency = logItem.getLatencyMs() != null ? logItem.getLatencyMs() : 0;
            int status = logItem.getHttpStatus() != null ? logItem.getHttpStatus().intValue() : 200;
            BigDecimal cost = logItem.getEstimatedCost() != null ? logItem.getEstimatedCost() : BigDecimal.ZERO;

            totalPrompt += prompt;
            totalCompletion += completion;
            totalCacheRead += cacheRead;
            totalLatency += latency;
            if (status >= 200 && status < 300) {
                successCount += 1;
            }
            totalCost = totalCost.add(cost);

            String displayName = resolveModelDisplayName(logItem, modelDisplayByGatewayId);
            String providerName = resolveProviderName(logItem, providerNameByGatewayId, providerNameById);
            String dateKey = logItem.getCreateTime() != null
                    ? logItem.getCreateTime().toLocalDate().toString()
                    : today.toString();

            DailyBucket dayBucket = totalDailyMap.get(dateKey);
            if (dayBucket != null) {
                dayBucket.add(prompt, completion, cost);
            }

            ModelBucket modelBucket = modelBucketMap.computeIfAbsent(
                    displayName, k -> new ModelBucket(displayName, providerName, dateAxis));
            modelBucket.add(dateKey, prompt, completion, cost, latency);

            if (records.size() < 100) {
                records.add(GwUsageRecordVO.builder()
                        .requestId(logItem.getRequestId())
                        .userId(logItem.getUserId())
                        .providerId(logItem.getProviderId())
                        .providerName(providerName)
                        .gatewayModelId(logItem.getGatewayModelId())
                        .upstreamModelName(logItem.getUpstreamModelName())
                        .modelDisplayName(displayName)
                        .httpStatus(status)
                        .promptTokens(prompt)
                        .completionTokens(completion)
                        .cacheReadTokens(cacheRead)
                        .estimatedCost(cost)
                        .latencyMs(latency)
                        .ttftMs(logItem.getTtftMs())
                        .createTime(logItem.getCreateTime())
                        .build());
            }
        }

        List<GwDailyUsageVO> dailySeries = totalDailyMap.values().stream()
                .map(DailyBucket::toVO)
                .toList();

        List<GwModelUsageVO> modelSeries = modelBucketMap.values().stream()
                .map(ModelBucket::toVO)
                .toList();

        int avgLatencyMs = logs.isEmpty() ? 0 : (int) Math.round((double) totalLatency / logs.size());
        double successRate = logs.isEmpty() ? 100.0
                : BigDecimal.valueOf(successCount * 100.0 / logs.size()).setScale(1, RoundingMode.HALF_UP).doubleValue();

        return GwMyUsageSummaryVO.builder()
                .days(safeDays)
                .totalRequests((long) logs.size())
                .totalPromptTokens(totalPrompt)
                .totalCompletionTokens(totalCompletion)
                .totalCacheReadTokens(totalCacheRead)
                .totalTokens(totalPrompt + totalCompletion)
                .totalEstimatedCost(totalCost)
                .avgLatencyMs(avgLatencyMs)
                .successRate(successRate)
                .dailySeries(dailySeries)
                .modelSeries(modelSeries)
                .records(records)
                .build();
    }

    private String resolveModelDisplayName(GwUsageLogEntity logItem, Map<String, String> modelDisplayByGatewayId) {
        String gwId = logItem.getGatewayModelId();
        if (StringUtils.hasText(gwId)) {
            if (modelDisplayByGatewayId.containsKey(gwId)) {
                return modelDisplayByGatewayId.get(gwId);
            }
            // 处理三段 ULID wire ID（gwm_<orgId>_<providerId>_<modelId>），按末段匹配目录主键
            if (gwId.startsWith("gwm_")) {
                String[] parts = gwId.split("_");
                if (parts.length >= 4) {
                    String tailId = "gwm_" + parts[parts.length - 1];
                    if (modelDisplayByGatewayId.containsKey(tailId)) {
                        return modelDisplayByGatewayId.get(tailId);
                    }
                    if (modelDisplayByGatewayId.containsKey(parts[parts.length - 1])) {
                        return modelDisplayByGatewayId.get(parts[parts.length - 1]);
                    }
                }
            }
        }
        if (StringUtils.hasText(logItem.getUpstreamModelName())) {
            return logItem.getUpstreamModelName();
        }
        return StringUtils.hasText(gwId) ? gwId : "unknown";
    }

    private String resolveProviderName(
            GwUsageLogEntity logItem,
            Map<String, String> providerNameByGatewayId,
            Map<String, String> providerNameById) {
        if (StringUtils.hasText(logItem.getProviderId()) && providerNameById.containsKey(logItem.getProviderId())) {
            return providerNameById.get(logItem.getProviderId());
        }
        if (StringUtils.hasText(logItem.getGatewayModelId()) && providerNameByGatewayId.containsKey(logItem.getGatewayModelId())) {
            return providerNameByGatewayId.get(logItem.getGatewayModelId());
        }
        return "AI Gateway";
    }

    private static final class DailyBucket {
        private final String date;
        private long requests;
        private long promptTokens;
        private long completionTokens;
        private BigDecimal cost = BigDecimal.ZERO;

        private DailyBucket(String date) {
            this.date = date;
        }

        private void add(int prompt, int completion, BigDecimal c) {
            this.requests += 1;
            this.promptTokens += prompt;
            this.completionTokens += completion;
            if (c != null) {
                this.cost = this.cost.add(c);
            }
        }

        private GwDailyUsageVO toVO() {
            return GwDailyUsageVO.builder()
                    .date(date)
                    .requests(requests)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(promptTokens + completionTokens)
                    .estimatedCost(cost)
                    .build();
        }
    }

    private static final class ModelBucket {
        private final String modelName;
        private final String providerName;
        private final Map<String, DailyBucket> dailyMap = new LinkedHashMap<>();
        private long requests;
        private long promptTokens;
        private long completionTokens;
        private long totalLatency;
        private BigDecimal cost = BigDecimal.ZERO;

        private ModelBucket(String modelName, String providerName, List<String> dateAxis) {
            this.modelName = modelName;
            this.providerName = providerName;
            for (String d : dateAxis) {
                this.dailyMap.put(d, new DailyBucket(d));
            }
        }

        private void add(String dateKey, int prompt, int completion, BigDecimal c, int latencyMs) {
            this.requests += 1;
            this.promptTokens += prompt;
            this.completionTokens += completion;
            this.totalLatency += latencyMs;
            if (c != null) {
                this.cost = this.cost.add(c);
            }
            DailyBucket day = dailyMap.get(dateKey);
            if (day != null) {
                day.add(prompt, completion, c);
            }
        }

        private GwModelUsageVO toVO() {
            return GwModelUsageVO.builder()
                    .modelKey(modelName)
                    .modelName(modelName)
                    .providerName(providerName)
                    .requests(requests)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(promptTokens + completionTokens)
                    .estimatedCost(cost)
                    .avgLatencyMs(requests == 0 ? 0 : (int) Math.round((double) totalLatency / requests))
                    .daily(dailyMap.values().stream().map(DailyBucket::toVO).toList())
                    .build();
        }
    }

    /**
     * 员工提交额度重置或提额申请。
     */
    @Transactional(rollbackFor = Exception.class)
    public GwResetRequestVO submitResetRequest(String organizationId, String userId, String reason) {
        GwUsageResetRequestEntity entity = new GwUsageResetRequestEntity();
        entity.setId(UlidGenerator.nextId("urr_"));
        entity.setOrganizationId(organizationId);
        entity.setUserId(userId);
        entity.setReason(StringUtils.hasText(reason) ? reason.trim() : "申请重置或提高 AI 网关额度");
        entity.setStatus("pending");
        entity.setCreateTime(LocalDateTime.now());
        resetRequestDao.insert(entity);
        return toResetVO(entity);
    }

    /**
     * 组织管理员审批提额/重置申请：审批通过后立即清零成员周期计数（并按需提高限额）恢复放行。
     */
    @Transactional(rollbackFor = Exception.class)
    public GwResetRequestVO reviewResetRequest(String organizationId, String requestId, String reviewerId, GwResetReviewForm form) {
        GwUsageResetRequestEntity entity = resetRequestDao.selectById(requestId);
        if (entity == null || !organizationId.equals(entity.getOrganizationId())) {
            throw DenApiException.notFound("提额申请记录不存在");
        }
        if (!"pending".equals(entity.getStatus())) {
            throw DenApiException.conflict("already_reviewed", "该申请已完成审批，无需重复处理");
        }

        boolean approved = form == null || Boolean.TRUE.equals(form.getApproved());
        entity.setStatus(approved ? "approved" : "rejected");
        entity.setReviewerId(reviewerId);
        entity.setReviewNote(form != null ? form.getReviewNote() : null);
        entity.setReviewedAt(LocalDateTime.now());
        resetRequestDao.updateById(entity);

        if (approved) {
            quotaGuardService.resetMemberCounters(organizationId, entity.getUserId());
            if (form != null && (form.getNewDailyTokenLimit() != null || form.getNewMonthlyTokenLimit() != null)) {
                GwUsageLimitPolicyEntity current = quotaGuardService.findEffectivePolicy(organizationId, entity.getUserId());
                GwQuotaPolicyForm newPolicy = new GwQuotaPolicyForm();
                newPolicy.setDailyTokenLimit(form.getNewDailyTokenLimit() != null
                        ? form.getNewDailyTokenLimit()
                        : (current != null ? current.getDailyTokenLimit() : null));
                newPolicy.setMonthlyTokenLimit(form.getNewMonthlyTokenLimit() != null
                        ? form.getNewMonthlyTokenLimit()
                        : (current != null ? current.getMonthlyTokenLimit() : null));
                newPolicy.setDailyCostLimit(current != null ? current.getDailyCostLimit() : null);
                newPolicy.setMonthlyCostLimit(current != null ? current.getMonthlyCostLimit() : null);
                newPolicy.setRpmLimit(current != null && current.getRpmLimit() != null ? current.getRpmLimit() : 60);
                quotaGuardService.upsertPolicy(organizationId, "member", entity.getUserId(), newPolicy);
            }
        }
        return toResetVO(entity);
    }

    private BigDecimal calculateCost(int promptTokens, int completionTokens, BigDecimal inputPrice, BigDecimal outputPrice) {
        BigDecimal inCost = inputPrice != null
                ? inputPrice.multiply(BigDecimal.valueOf(Math.max(0, promptTokens))).divide(ONE_MILLION, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal outCost = outputPrice != null
                ? outputPrice.multiply(BigDecimal.valueOf(Math.max(0, completionTokens))).divide(ONE_MILLION, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        return inCost.add(outCost).setScale(6, RoundingMode.HALF_UP);
    }

    private GwResetRequestVO toResetVO(GwUsageResetRequestEntity entity) {
        return GwResetRequestVO.builder()
                .id(entity.getId())
                .organizationId(entity.getOrganizationId())
                .userId(entity.getUserId())
                .reason(entity.getReason())
                .status(entity.getStatus())
                .reviewerId(entity.getReviewerId())
                .reviewNote(entity.getReviewNote())
                .reviewedAt(entity.getReviewedAt())
                .createTime(entity.getCreateTime())
                .build();
    }
}
