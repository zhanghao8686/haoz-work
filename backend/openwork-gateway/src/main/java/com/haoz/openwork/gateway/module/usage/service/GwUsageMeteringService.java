package com.haoz.openwork.gateway.module.usage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.proxy.service.GwUsageRecorder;
import com.haoz.openwork.gateway.module.quota.domain.entity.GwUsageLimitPolicyEntity;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.haoz.openwork.gateway.module.usage.dao.GwUsageLogDao;
import com.haoz.openwork.gateway.module.usage.dao.GwUsageResetRequestDao;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageLogEntity;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageResetRequestEntity;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetReviewForm;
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
import java.time.LocalDateTime;
import java.util.List;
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

    private final GwUsageLogDao usageLogDao;
    private final GwUsageResetRequestDao resetRequestDao;
    private final GwQuotaGuardService quotaGuardService;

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
        LocalDateTime since = LocalDateTime.now().minusDays(safeDays);

        LambdaQueryWrapper<GwUsageLogEntity> wrapper = new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getOrganizationId, organizationId)
                .ge(GwUsageLogEntity::getCreateTime, since)
                .orderByDesc(GwUsageLogEntity::getCreateTime);
        if (StringUtils.hasText(userId)) {
            wrapper.eq(GwUsageLogEntity::getUserId, userId);
        }
        List<GwUsageLogEntity> logs = usageLogDao.selectList(wrapper);

        long totalPrompt = 0;
        long totalCompletion = 0;
        long totalCacheRead = 0;
        BigDecimal totalCost = BigDecimal.ZERO;

        for (GwUsageLogEntity logItem : logs) {
            totalPrompt += logItem.getPromptTokens() != null ? logItem.getPromptTokens() : 0;
            totalCompletion += logItem.getCompletionTokens() != null ? logItem.getCompletionTokens() : 0;
            totalCacheRead += logItem.getCacheReadTokens() != null ? logItem.getCacheReadTokens() : 0;
            if (logItem.getEstimatedCost() != null) {
                totalCost = totalCost.add(logItem.getEstimatedCost());
            }
        }

        List<GwUsageRecordVO> records = logs.stream()
                .limit(100)
                .map(r -> GwUsageRecordVO.builder()
                        .requestId(r.getRequestId())
                        .providerId(r.getProviderId())
                        .gatewayModelId(r.getGatewayModelId())
                        .httpStatus(r.getHttpStatus() != null ? r.getHttpStatus().intValue() : 200)
                        .promptTokens(r.getPromptTokens())
                        .completionTokens(r.getCompletionTokens())
                        .cacheReadTokens(r.getCacheReadTokens())
                        .estimatedCost(r.getEstimatedCost())
                        .latencyMs(r.getLatencyMs())
                        .ttftMs(r.getTtftMs())
                        .createTime(r.getCreateTime())
                        .build())
                .toList();

        return GwMyUsageSummaryVO.builder()
                .days(safeDays)
                .totalRequests((long) logs.size())
                .totalPromptTokens(totalPrompt)
                .totalCompletionTokens(totalCompletion)
                .totalCacheReadTokens(totalCacheRead)
                .totalTokens(totalPrompt + totalCompletion)
                .totalEstimatedCost(totalCost)
                .records(records)
                .build();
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
