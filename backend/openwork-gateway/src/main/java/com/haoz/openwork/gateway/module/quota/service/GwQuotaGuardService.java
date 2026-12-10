package com.haoz.openwork.gateway.module.quota.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.proxy.service.GwQuotaGuard;
import com.haoz.openwork.gateway.module.quota.dao.GwUsageLimitPolicyDao;
import com.haoz.openwork.gateway.module.quota.domain.entity.GwUsageLimitPolicyEntity;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * AI 网关实时限流（RPM）与日/月额度拦截服务（基于 Redis 原子计数，成员专属策略优先于组织默认策略）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class GwQuotaGuardService implements GwQuotaGuard {

    private static final int DEFAULT_RPM_LIMIT = 60;
    private static final BigDecimal MICRO_SCALE = BigDecimal.valueOf(1_000_000L);
    private static final DateTimeFormatter MINUTE_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyyMM");

    private final GwUsageLimitPolicyDao limitPolicyDao;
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

    /**
     * 转发上游前实时拦截：校验每分钟请求数（RPM）以及日/月 Token 与费用上限，超限抛出 429。
     */
    @Override
    public void checkBeforeForward(String organizationId, String userId) {
        GwUsageLimitPolicyEntity policy = findEffectivePolicy(organizationId, userId);
        int rpmLimit = policy != null && policy.getRpmLimit() != null ? policy.getRpmLimit() : DEFAULT_RPM_LIMIT;

        // 1. 校验每分钟请求数（RPM）
        String rpmKey = rpmKey(organizationId, userId);
        Long currentRpm = redisTemplate.opsForValue().increment(rpmKey);
        if (currentRpm != null && currentRpm == 1L) {
            redisTemplate.expire(rpmKey, Duration.ofSeconds(70));
        }
        if (currentRpm != null && currentRpm > rpmLimit) {
            throw new DenApiException(429, "rate_limit_exceeded", "请求过于频繁，已触发每分钟请求数上限（RPM=" + rpmLimit + "）");
        }

        if (policy == null) {
            return;
        }

        // 2. 校验日/月 Token 与费用上限
        UsageCounters counters = getCurrentCounters(organizationId, userId);
        if (policy.getDailyTokenLimit() != null && counters.dailyTokens() >= policy.getDailyTokenLimit()) {
            throw new DenApiException(429, "daily_token_limit_exceeded", "今日 Token 额度已用完，可在客户端申请提额");
        }
        if (policy.getMonthlyTokenLimit() != null && counters.monthlyTokens() >= policy.getMonthlyTokenLimit()) {
            throw new DenApiException(429, "monthly_token_limit_exceeded", "本月 Token 额度已用完，可在客户端申请提额");
        }
        if (policy.getDailyCostLimit() != null && counters.dailyCost().compareTo(policy.getDailyCostLimit()) >= 0) {
            throw new DenApiException(429, "daily_cost_limit_exceeded", "今日费用额度已用完，可在客户端申请提额");
        }
        if (policy.getMonthlyCostLimit() != null && counters.monthlyCost().compareTo(policy.getMonthlyCostLimit()) >= 0) {
            throw new DenApiException(429, "monthly_cost_limit_exceeded", "本月费用额度已用完，可在客户端申请提额");
        }
    }

    /**
     * 累加成员当日/当月的 Token 与费用计数（原子整数递增，避免并发丢数）。
     */
    public void addUsageCounters(String organizationId, String userId, long totalTokens, BigDecimal cost) {
        if (totalTokens > 0) {
            String dayTokenKey = dayTokenKey(organizationId, userId);
            redisTemplate.opsForValue().increment(dayTokenKey, totalTokens);
            redisTemplate.expire(dayTokenKey, Duration.ofHours(48));

            String monthTokenKey = monthTokenKey(organizationId, userId);
            redisTemplate.opsForValue().increment(monthTokenKey, totalTokens);
            redisTemplate.expire(monthTokenKey, Duration.ofDays(35));
        }
        if (cost != null && cost.compareTo(BigDecimal.ZERO) > 0) {
            long microCost = cost.multiply(MICRO_SCALE).setScale(0, RoundingMode.HALF_UP).longValue();
            if (microCost > 0) {
                String dayCostKey = dayCostKey(organizationId, userId);
                redisTemplate.opsForValue().increment(dayCostKey, microCost);
                redisTemplate.expire(dayCostKey, Duration.ofHours(48));

                String monthCostKey = monthCostKey(organizationId, userId);
                redisTemplate.opsForValue().increment(monthCostKey, microCost);
                redisTemplate.expire(monthCostKey, Duration.ofDays(35));
            }
        }
    }

    /**
     * 读取成员当前周期已消耗的 Token 与费用计数。
     */
    public UsageCounters getCurrentCounters(String organizationId, String userId) {
        long dailyTokens = readLong(dayTokenKey(organizationId, userId));
        long monthlyTokens = readLong(monthTokenKey(organizationId, userId));
        BigDecimal dailyCost = BigDecimal.valueOf(readLong(dayCostKey(organizationId, userId)))
                .divide(MICRO_SCALE, 6, RoundingMode.HALF_UP);
        BigDecimal monthlyCost = BigDecimal.valueOf(readLong(monthCostKey(organizationId, userId)))
                .divide(MICRO_SCALE, 6, RoundingMode.HALF_UP);
        return new UsageCounters(dailyTokens, monthlyTokens, dailyCost, monthlyCost);
    }

    /**
     * 清零成员当日/当月已用计数与当前分钟 RPM 计数（管理员审批提额/重置通过后立即恢复放行）。
     */
    public void resetMemberCounters(String organizationId, String userId) {
        redisTemplate.delete(dayTokenKey(organizationId, userId));
        redisTemplate.delete(monthTokenKey(organizationId, userId));
        redisTemplate.delete(dayCostKey(organizationId, userId));
        redisTemplate.delete(monthCostKey(organizationId, userId));
        redisTemplate.delete(rpmKey(organizationId, userId));
    }

    private long readLong(String key) {
        String raw = redisTemplate.opsForValue().get(key);
        if (!StringUtils.hasText(raw)) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    private String rpmKey(String orgId, String userId) {
        return "gw:rpm:" + orgId + ":" + userId + ":" + LocalDateTime.now().format(MINUTE_FMT);
    }

    private String dayTokenKey(String orgId, String userId) {
        return "gw:usage:day:" + orgId + ":" + userId + ":" + LocalDate.now().format(DAY_FMT);
    }

    private String monthTokenKey(String orgId, String userId) {
        return "gw:usage:month:" + orgId + ":" + userId + ":" + LocalDate.now().format(MONTH_FMT);
    }

    private String dayCostKey(String orgId, String userId) {
        return "gw:cost:day:" + orgId + ":" + userId + ":" + LocalDate.now().format(DAY_FMT);
    }

    private String monthCostKey(String orgId, String userId) {
        return "gw:cost:month:" + orgId + ":" + userId + ":" + LocalDate.now().format(MONTH_FMT);
    }

    public record UsageCounters(long dailyTokens, long monthlyTokens, BigDecimal dailyCost, BigDecimal monthlyCost) {}
}
