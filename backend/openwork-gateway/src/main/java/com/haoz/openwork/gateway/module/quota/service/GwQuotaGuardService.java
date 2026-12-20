package com.haoz.openwork.gateway.module.quota.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.proxy.service.GwQuotaGuard;
import com.haoz.openwork.gateway.module.quota.dao.GwUsageLimitPolicyDao;
import com.haoz.openwork.gateway.module.quota.domain.entity.GwUsageLimitPolicyEntity;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.usage.dao.GwUsageLogDao;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Redis 控制频率，PostgreSQL 明细控制硬额度。成员专属策略优先于组织默认策略。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class GwQuotaGuardService implements GwQuotaGuard {

    private static final int DEFAULT_RPM_LIMIT = 60;
    private static final DateTimeFormatter MINUTE_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private final GwUsageLimitPolicyDao limitPolicyDao;
    private final GwUsageLogDao usageLogDao;
    private final org.mybatis.spring.SqlSessionTemplate session;
    private final StringRedisTemplate redisTemplate;

    /**
     * 新增或更新组织默认额度策略（scope_type=org_default）或成员专属额度策略（scope_type=member）。
     */
    @Transactional(rollbackFor = Exception.class)
    public GwUsageLimitPolicyEntity upsertPolicy(String organizationId, String scopeType, String userId, GwQuotaPolicyForm form) {
        if (!"org_default".equals(scopeType) && !"member".equals(scopeType)) {
            throw DenApiException.badRequest("invalid_scope_type", "额度范围仅支持 org_default 或 member");
        }
        if ("member".equals(scopeType) && !StringUtils.hasText(userId)) {
            throw DenApiException.badRequest("user_id_required", "成员专属额度必须指定 userId");
        }
        if ("org_default".equals(scopeType)) limitPolicyDao.lockPolicy(organizationId);
        else lockBudget(organizationId, userId);

        LambdaQueryWrapper<GwUsageLimitPolicyEntity> query = new LambdaQueryWrapper<GwUsageLimitPolicyEntity>()
                .eq(GwUsageLimitPolicyEntity::getOrganizationId, organizationId)
                .eq(GwUsageLimitPolicyEntity::getScopeType, scopeType);
        if ("member".equals(scopeType)) {
            query.eq(GwUsageLimitPolicyEntity::getUserId, userId);
        } else {
            query.isNull(GwUsageLimitPolicyEntity::getUserId);
        }

        GwUsageLimitPolicyEntity existing = limitPolicyDao.selectOne(query);
        boolean isCreate = existing == null;
        GwUsageLimitPolicyEntity entity = isCreate ? new GwUsageLimitPolicyEntity() : existing;
        if (isCreate) {
            entity.setId(UlidGenerator.nextId("lim_"));
            entity.setOrganizationId(organizationId);
            entity.setScopeType(scopeType);
            entity.setUserId("member".equals(scopeType) ? userId : null);
        }
        entity.setDailyTokenLimit(form.getDailyTokenLimit());
        entity.setMonthlyTokenLimit(form.getMonthlyTokenLimit());
        entity.setDailyCostLimit(form.getDailyCostLimit());
        entity.setMonthlyCostLimit(form.getMonthlyCostLimit());
        entity.setRpmLimit(form.getRpmLimit() != null && form.getRpmLimit() > 0 ? form.getRpmLimit() : DEFAULT_RPM_LIMIT);
        entity.setUpdateTime(LocalDateTime.now());

        if (isCreate) {
            limitPolicyDao.insert(entity);
        } else {
            limitPolicyDao.updateById(entity);
        }
        return entity;
    }

    /**
     * 查询成员当前生效的额度策略：优先取成员专属配置，未配置时回退到组织默认配置。
     */
    public GwUsageLimitPolicyEntity findEffectivePolicy(String organizationId, String userId) {
        GwUsageLimitPolicyEntity memberPolicy = limitPolicyDao.selectOne(
                new LambdaQueryWrapper<GwUsageLimitPolicyEntity>()
                        .eq(GwUsageLimitPolicyEntity::getOrganizationId, organizationId)
                        .eq(GwUsageLimitPolicyEntity::getScopeType, "member")
                        .eq(GwUsageLimitPolicyEntity::getUserId, userId));
        if (memberPolicy != null) {
            return memberPolicy;
        }
        return limitPolicyDao.selectOne(
                new LambdaQueryWrapper<GwUsageLimitPolicyEntity>()
                        .eq(GwUsageLimitPolicyEntity::getOrganizationId, organizationId)
                        .eq(GwUsageLimitPolicyEntity::getScopeType, "org_default"));
    }

    /** 固定先策略后成员，事务结束由数据库释放。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockBudget(String organizationId, String userId) {
        limitPolicyDao.readPolicy(organizationId);
        limitPolicyDao.lockMember(organizationId.length() + ":" + organizationId + userId);
        // 限频检查可能读过旧策略，获得事务锁后重新读取硬额度。
        session.clearCache();
    }

    /** Redis 不可用时不放开限频，不影响已有预占的结算。 */
    @Override
    public void checkBeforeForward(String organizationId, String userId) {
        GwUsageLimitPolicyEntity policy = findEffectivePolicy(organizationId, userId);
        int rpmLimit = policy != null && policy.getRpmLimit() != null ? policy.getRpmLimit() : DEFAULT_RPM_LIMIT;

        // 1. 校验每分钟请求数（RPM）
        String rpmKey = rpmKey(organizationId, userId);
        Long currentRpm;
        try {
            currentRpm = redisTemplate.opsForValue().increment(rpmKey);
            if (currentRpm == null) throw unavailable();
            if (currentRpm == 1L) redisTemplate.expire(rpmKey, Duration.ofSeconds(70));
        } catch (DataAccessException failure) {
            throw unavailable();
        }
        if (currentRpm > rpmLimit) {
            throw new DenApiException(429, "rate_limit_exceeded", "请求过于频繁，已触发每分钟请求数上限（RPM=" + rpmLimit + "）");
        }

    }

    /** 对外只暴露恢复提示。 */
    private DenApiException unavailable() {
        return new DenApiException(503, "rate_limit_unavailable", "限频服务暂不可用，请稍后重试");
    }

    /** 在持有成员事务锁时检查已结用量和本次在内的全部未决占用。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkBudget(String org, String user, long tokens, BigDecimal cost) {
        var policy = findEffectivePolicy(org, user);
        if (policy == null) return;
        boolean monetary = policy.getDailyCostLimit() != null || policy.getMonthlyCostLimit() != null;
        if (!monetary && policy.getDailyTokenLimit() == null && policy.getMonthlyTokenLimit() == null) return;
        var current = usageLogDao.budget(org, user);
        if (tokens <= 0 || current.pendingWithoutLimit() || (monetary && cost.signum() <= 0)
                || (policy.getDailyCostLimit() != null && current.dayPriceMissing())
                || (policy.getMonthlyCostLimit() != null && current.monthPriceMissing())) {
            throw DenApiException.conflict("budget_unknown", "缺少可信的用量上限或费用依据，请联系管理员核对");
        }
        if (policy.getDailyTokenLimit() != null && tokens > policy.getDailyTokenLimit() - current.dayTokens()) {
            throw new DenApiException(429, "daily_token_limit_exceeded", "今日 Token 额度已用完，可在客户端申请提额");
        }
        if (policy.getMonthlyTokenLimit() != null && tokens > policy.getMonthlyTokenLimit() - current.monthTokens()) {
            throw new DenApiException(429, "monthly_token_limit_exceeded", "本月 Token 额度已用完，可在客户端申请提额");
        }
        if (policy.getDailyCostLimit() != null && current.dayCost().add(cost).compareTo(policy.getDailyCostLimit()) > 0) {
            throw new DenApiException(429, "daily_cost_limit_exceeded", "今日费用额度已用完，可在客户端申请提额");
        }
        if (policy.getMonthlyCostLimit() != null && current.monthCost().add(cost).compareTo(policy.getMonthlyCostLimit()) > 0) {
            throw new DenApiException(429, "monthly_cost_limit_exceeded", "本月费用额度已用完，可在客户端申请提额");
        }
    }

    /** 读取额度占用，实际消费报表另外只统计已结算记录。 */
    public UsageCounters getCurrentCounters(String organizationId, String userId) {
        var budget = usageLogDao.budget(organizationId, userId);
        return new UsageCounters(budget.dayTokens(), budget.monthTokens(), budget.dayCost(), budget.monthCost());
    }

    /** 重置审批以已提交的审批时间为界，只在提交后清理频率缓存。 */
    public void resetMemberCounters(String organizationId, String userId) {
        String key = rpmKey(organizationId, userId);
        Runnable clear = () -> {
            try {
                redisTemplate.delete(key);
            } catch (DataAccessException ignored) {
                // 短期限频缓存自然过期，硬额度不依赖缓存。
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            clear.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { clear.run(); }
        });
    }

    /** 保留现有分钟限频键。 */
    private String rpmKey(String orgId, String userId) {
        return "gw:rpm:" + orgId + ":" + userId + ":" + LocalDateTime.now().format(MINUTE_FMT);
    }

    public record UsageCounters(long dailyTokens, long monthlyTokens, BigDecimal dailyCost, BigDecimal monthlyCost) {}
}
