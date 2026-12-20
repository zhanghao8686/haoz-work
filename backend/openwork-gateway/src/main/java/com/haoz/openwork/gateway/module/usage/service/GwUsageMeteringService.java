package com.haoz.openwork.gateway.module.usage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.api.GatewayUsageFacade;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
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

/**
 * AI 网关预占、幂等结算、成员用量查询与提额审批。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GwUsageMeteringService implements GwUsageRecorder, GatewayUsageFacade {

    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000L);
    private static final ZoneId GMT8 = ZoneId.of("Asia/Shanghai");

    private final GwUsageLogDao usageLogDao;
    private final GwUsageResetRequestDao resetRequestDao;
    private final GwQuotaGuardService quotaGuardService;
    private final GwCatalogFacade catalogFacade;

    /** 按尝试顺序返回本人这一轮的脱敏记录，不能按用量重置窗口截断。 */
    @Override
    public List<AttemptSummary> turnAttempts(String org, String user, String turnId) {
        return usageLogDao.selectList(new LambdaQueryWrapper<GwUsageLogEntity>()
                .select(GwUsageLogEntity::getRequestId, GwUsageLogEntity::getUsagePurpose,
                        GwUsageLogEntity::getAttemptState, GwUsageLogEntity::getCostState,
                        GwUsageLogEntity::getGatewayModelId, GwUsageLogEntity::getUpstreamModelName)
                .eq(GwUsageLogEntity::getOrganizationId, org).eq(GwUsageLogEntity::getUserId, user)
                .eq(GwUsageLogEntity::getTurnId, turnId).orderByAsc(GwUsageLogEntity::getId)).stream()
                .map(log -> new AttemptSummary(log.getRequestId(), log.getUsagePurpose(), log.getAttemptState(),
                        log.getCostState(), log.getGatewayModelId(), log.getUpstreamModelName())).toList();
    }

    /** 只信任明确配置的正单价。旧目录的零值可能是缺省值。 */
    private boolean priced(UsageEvent event) {
        return event.inputPricePerMillion() != null && event.inputPricePerMillion().signum() > 0
                && event.outputPricePerMillion() != null && event.outputPricePerMillion().signum() > 0;
    }

    /** 预占行独立提交，调用者只在插入成功时发出请求。 */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean reserve(Attempt attempt) {
        var event = attempt.event();
        var entity = row(attempt.response(0, 0, 0, 0, 0, null), "reserved");
        quotaGuardService.checkBeforeForward(event.organizationId(), event.userId());
        quotaGuardService.lockBudget(event.organizationId(), event.userId());
        if (usageLogDao.exists(new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getRequestId, event.requestId()))) return false;
        BigDecimal cost = priced(event) ? event.inputPricePerMillion().max(event.outputPricePerMillion())
                .multiply(BigDecimal.valueOf(attempt.maxTokens())).divide(ONE_MILLION, 6, RoundingMode.CEILING)
                : BigDecimal.ZERO;
        quotaGuardService.checkBudget(event.organizationId(), event.userId(), attempt.maxTokens(), cost);
        entity.setReservedTokens(attempt.maxTokens());
        entity.setReservedCost(cost);
        return usageLogDao.insertIdempotent(entity) == 1;
    }

    /** 未收到完整用量时不得当作零消费结算。 */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean finish(Attempt attempt, String state) {
        if (!List.of("settled", "released", "unknown").contains(state)) throw new IllegalArgumentException("无效计量状态");
        var e = attempt.event();
        if ("settled".equals(state) && (e.promptTokens() < 0 || e.completionTokens() < 0)) state = "unknown";
        var entity = row(attempt, state);
        quotaGuardService.lockBudget(e.organizationId(), e.userId());
        boolean changed = usageLogDao.finish(entity) == 1;
        if (changed && "unknown".equals(state)) log.warn("上游用量待核实，提供商={}", e.providerId());
        if (changed && "settled".equals(state) && attempt.maxTokens() > 0
                && (long) e.promptTokens() + e.completionTokens() > attempt.maxTokens()) {
            log.error("实际用量超过约定上限，已按实记录，请核查路由。提供商={}", e.providerId());
        }
        return changed;
    }

    /** 只兼容导入已有的外部调用回执；实时转发必须先预占。 */
    @Transactional(rollbackFor = Exception.class)
    public boolean recordSync(UsageEvent event) {
        var entity = row(new Attempt(event, "external", null, 0), "settled");
        quotaGuardService.lockBudget(event.organizationId(), event.userId());
        return usageLogDao.insertIdempotent(entity) == 1;
    }

    /** 不记录问题、模型正文和外部密钥。 */
    private GwUsageLogEntity row(Attempt attempt, String state) {
        UsageEvent event = attempt.event();
        if (!StringUtils.hasText(event.organizationId()) || !StringUtils.hasText(event.userId())
                || !StringUtils.hasText(attempt.purpose()) || attempt.maxTokens() < 0
                || "external".equals(attempt.purpose()) != StringUtils.hasText(event.apiKeyId())) {
            throw new IllegalArgumentException("调用身份、密钥或用途不匹配");
        }
        if (event.requestId() == null || !event.requestId().matches("[A-Za-z0-9._:-]{1,64}")) {
            throw DenApiException.badRequest("invalid_request_id", "请求号格式不正确");
        }
        boolean settled = state.equals("settled");
        GwUsageLogEntity entity = new GwUsageLogEntity();
        entity.setTurnId(attempt.turnId());
        entity.setUsagePurpose(attempt.purpose());
        entity.setAttemptState(state);
        entity.setReservedCost(BigDecimal.ZERO);
        entity.setReservedTokens(0L);
        entity.setCostState(settled ? (priced(event) ? "estimated" : "unpriced") : "unmetered");
        entity.setRequestId(event.requestId());
        entity.setOrganizationId(event.organizationId());
        entity.setUserId(event.userId());
        entity.setApiKeyId(event.apiKeyId());
        entity.setProviderId(event.providerId());
        entity.setGatewayModelId(event.gatewayModelId());
        entity.setUpstreamModelName(event.upstreamModelName());
        entity.setHttpStatus((short) event.httpStatus());
        entity.setPromptTokens(settled ? Math.max(0, event.promptTokens()) : 0);
        entity.setCompletionTokens(settled ? Math.max(0, event.completionTokens()) : 0);
        entity.setCacheReadTokens(settled ? Math.max(0, event.cacheReadTokens()) : 0);
        entity.setEstimatedCost(settled && priced(event) ? calculateCost(event.promptTokens(), event.completionTokens(),
                event.inputPricePerMillion(), event.outputPricePerMillion()) : BigDecimal.ZERO);
        entity.setLatencyMs(Math.max(0, event.latencyMs()));
        entity.setTtftMs(event.ttftMs());
        return entity;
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

    /** 先在库中过滤再取最近明细，不能在原来的一百条消费中寻找未决请求。 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GwMyUsageSummaryVO attempts(String org, int days, Filter filter) {
        var summary = getOrgUsageSummary(org, days);
        var since = LocalDate.now(GMT8).minusDays(summary.getDays() - 1L).atStartOfDay();
        summary.setPendingAttempts(usageLogDao.selectCount(new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getOrganizationId, org)
                .ge(GwUsageLogEntity::getCreateTime, since)
                .in(GwUsageLogEntity::getAttemptState, "reserved", "unknown")));
        var query = new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getOrganizationId, org)
                .ge(GwUsageLogEntity::getCreateTime, since)
                .eq(StringUtils.hasText(filter.turnId()), GwUsageLogEntity::getTurnId, filter.turnId())
                .eq(StringUtils.hasText(filter.requestId()), GwUsageLogEntity::getRequestId, filter.requestId())
                .eq(StringUtils.hasText(filter.usagePurpose()), GwUsageLogEntity::getUsagePurpose, filter.usagePurpose())
                .eq(StringUtils.hasText(filter.attemptState()), GwUsageLogEntity::getAttemptState, filter.attemptState())
                .orderByDesc(GwUsageLogEntity::getCreateTime, GwUsageLogEntity::getId).last("LIMIT 101");
        var rows = usageLogDao.selectList(query);
        summary.setMoreAttempts(rows.size() > 100);
        var display = summary.getRecords().stream().collect(java.util.stream.Collectors.toMap(GwUsageRecordVO::getRequestId, r -> r));
        summary.setRecords(rows.stream().limit(100).map(row -> {
            var item = display.getOrDefault(row.getRequestId(), GwUsageRecordVO.builder()
                    .requestId(row.getRequestId()).providerId(row.getProviderId()).providerName(row.getProviderId())
                    .userId(row.getUserId()).gatewayModelId(row.getGatewayModelId()).upstreamModelName(row.getUpstreamModelName())
                    .modelDisplayName(row.getUpstreamModelName()).httpStatus(row.getHttpStatus().intValue())
                    .latencyMs(row.getLatencyMs()).ttftMs(row.getTtftMs()).createTime(row.getCreateTime()).build());
            item.setTurnId(row.getTurnId());
            item.setUsagePurpose(row.getUsagePurpose());
            item.setAttemptState(row.getAttemptState());
            item.setCostState(row.getCostState());
            item.setReservedTokens(row.getReservedTokens() > 0 ? row.getReservedTokens() : null);
            item.setReservedCost(row.getReservedCost().signum() > 0 ? row.getReservedCost() : null);
            item.setSettledCost(row.getSettledCost());
            item.setEstimatedCost("estimated".equals(row.getCostState()) || row.getEstimatedCost().signum() > 0
                    ? row.getEstimatedCost() : null);
            if ("settled".equals(row.getAttemptState())) {
                item.setPromptTokens(row.getPromptTokens());
                item.setCompletionTokens(row.getCompletionTokens());
                item.setCacheReadTokens(row.getCacheReadTokens());
            }
            item.setReviewable(reviewable(row));
            return item;
        }).toList());
        return summary;
    }

    /** 未决调用需先等候执行窗口结束；进程退出后遗留的预占也可按依据处理。 */
    private boolean reviewable(GwUsageLogEntity row) {
        return "unknown".equals(row.getAttemptState()) || "reserved".equals(row.getAttemptState())
                && row.getCreateTime().isBefore(LocalDateTime.now().minusMinutes(15));
    }

    /** 成员预算锁在账目行锁之前；重放只能得到原结果，不得再次覆写用量。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome reconcile(String org, String id, Receipt receipt) {
        boolean free = "free".equals(receipt.result());
        boolean measured = receipt.promptTokens() != null && receipt.completionTokens() != null;
        BigDecimal cost = free ? BigDecimal.ZERO : receipt.settledCost();
        if (!("unknown".equals(receipt.expectedState()) || "reserved".equals(receipt.expectedState()))
                || !(free || "charged".equals(receipt.result())) || receipt.settlementRef() == null
                || !receipt.settlementRef().matches("(BILL|REF|INV)-[A-Za-z0-9][A-Za-z0-9._-]{0,110}")
                || (free && receipt.settledCost() != null && receipt.settledCost().signum() != 0)
                || (!free && (!measured || cost == null || cost.signum() <= 0 || cost.scale() > 6
                    || cost.compareTo(BigDecimal.valueOf(1_000_000)) >= 0))
                || (receipt.promptTokens() == null) != (receipt.completionTokens() == null)
                || measured && (receipt.promptTokens() < 0 || receipt.completionTokens() < 0)) {
            throw DenApiException.badRequest("invalid_receipt", "请核实凭证编号、实际金额和完整用量");
        }
        var query = new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getOrganizationId, org).eq(GwUsageLogEntity::getRequestId, id);
        var before = usageLogDao.selectOne(query);
        if (before == null) throw DenApiException.notFound("未找到可核对的记录");
        quotaGuardService.lockBudget(org, before.getUserId());
        var row = usageLogDao.selectOne(query.last("FOR UPDATE"));
        if (row == null || !before.getUserId().equals(row.getUserId())) throw DenApiException.notFound("未找到可核对的记录");
        String state = measured ? "settled" : "released";
        String costState = free ? "confirmed_free" : "reconciled";
        if (receipt.settlementRef().equals(row.getSettlementRef()) && costState.equals(row.getCostState())
                && state.equals(row.getAttemptState()) && row.getSettledCost() != null && cost.compareTo(row.getSettledCost()) == 0
                && (!measured || receipt.promptTokens().equals(row.getPromptTokens())
                && receipt.completionTokens().equals(row.getCompletionTokens()))) {
            return new Outcome(id, state, costState, cost, false);
        }
        if (!receipt.expectedState().equals(row.getAttemptState()) || !reviewable(row) || row.getSettlementRef() != null) {
            throw DenApiException.conflict("receipt_conflict", "调用仍在进行或核对状态已变化，请刷新明细");
        }
        row.setAttemptState(state);
        row.setCostState(costState);
        row.setSettlementRef(receipt.settlementRef());
        row.setSettledCost(cost);
        if (measured) {
            row.setPromptTokens(receipt.promptTokens());
            row.setCompletionTokens(receipt.completionTokens());
        }
        if (usageLogDao.updateById(row) != 1) throw new IllegalStateException("费用核对写入失败");
        return new Outcome(id, state, costState, cost, true);
    }

    /**
     * 查询成员的计量覆盖详情与最新提额申请（用于客户端「技术明细」与「提额状态」展示）。
     */
    public UsageCoverageStats getUsageCoverageStats(String organizationId, String userId) {
        LambdaQueryWrapper<GwUsageLogEntity> wrapper = new LambdaQueryWrapper<GwUsageLogEntity>()
                .eq(GwUsageLogEntity::getAttemptState, "settled")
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
                if (List.of("unpriced", "unmetered", "unverified").contains(item.getCostState())) {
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
                .eq(GwUsageLogEntity::getAttemptState, "settled")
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
            log.warn("无法解析组织模型目录，组织={}", organizationId);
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
            BigDecimal cost = logItem.getSettledCost() != null ? logItem.getSettledCost() : logItem.getEstimatedCost();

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
                .unverifiedCosts(logs.stream().filter(row -> List.of("unverified", "unpriced", "unmetered")
                        .contains(row.getCostState())).count())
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
        GwUsageResetRequestEntity entity = resetRequestDao.selectOne(new LambdaQueryWrapper<GwUsageResetRequestEntity>()
                .eq(GwUsageResetRequestEntity::getId, requestId)
                .eq(GwUsageResetRequestEntity::getOrganizationId, organizationId).last("FOR UPDATE"));
        if (entity == null || !organizationId.equals(entity.getOrganizationId())) {
            throw DenApiException.notFound("提额申请记录不存在");
        }
        if (!"pending".equals(entity.getStatus())) {
            throw DenApiException.conflict("already_reviewed", "该申请已完成审批，无需重复处理");
        }

        boolean approved = form == null || Boolean.TRUE.equals(form.getApproved());
        quotaGuardService.lockBudget(organizationId, entity.getUserId());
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

    /** 合并两类用量后统一保留六位小数，避免拆分舍入超过预占上限。 */
    private BigDecimal calculateCost(int promptTokens, int completionTokens, BigDecimal inputPrice, BigDecimal outputPrice) {
        return inputPrice.multiply(BigDecimal.valueOf(promptTokens))
                .add(outputPrice.multiply(BigDecimal.valueOf(completionTokens)))
                .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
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
