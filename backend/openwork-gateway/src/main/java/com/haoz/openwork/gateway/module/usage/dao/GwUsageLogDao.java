package com.haoz.openwork.gateway.module.usage.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageLogEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Param;
import java.math.BigDecimal;

/**
 * AI 网关 Token 计量明细 DAO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Mapper
public interface GwUsageLogDao extends BaseMapper<GwUsageLogEntity> {

    /**
     * 按 request_id 幂等写入计量明细：同请求 ID 重复投递时返回 0，不会重复记账。
     */
    @Insert("""
            INSERT INTO gateway.gw_usage_log (
                request_id, organization_id, user_id, api_key_id, provider_id,
                gateway_model_id, upstream_model_name, http_status,
                prompt_tokens, completion_tokens, cache_read_tokens,
                estimated_cost, latency_ms, ttft_ms, create_time, turn_id, usage_purpose,
                attempt_state, cost_state, reserved_tokens, reserved_cost
            ) VALUES (
                #{requestId}, #{organizationId}, #{userId}, #{apiKeyId}, #{providerId},
                #{gatewayModelId}, #{upstreamModelName}, #{httpStatus},
                #{promptTokens}, #{completionTokens}, #{cacheReadTokens},
                #{estimatedCost}, #{latencyMs}, #{ttftMs}, clock_timestamp(), #{turnId}, #{usagePurpose},
                #{attemptState}, #{costState}, #{reservedTokens}, #{reservedCost}
            )
            ON CONFLICT (request_id) DO NOTHING
            """)
    int insertIdempotent(GwUsageLogEntity entity);

    /** 条件更新不允许跨用户或跨用途覆盖原账。 */
    @Update("""
            UPDATE gateway.gw_usage_log SET http_status=#{httpStatus}, latency_ms=#{latencyMs}, ttft_ms=#{ttftMs},
                prompt_tokens=#{promptTokens}, completion_tokens=#{completionTokens}, cache_read_tokens=#{cacheReadTokens},
                estimated_cost=#{estimatedCost}, attempt_state=#{attemptState}, cost_state=#{costState}
            WHERE request_id=#{requestId} AND organization_id=#{organizationId} AND user_id=#{userId}
                AND provider_id=#{providerId} AND gateway_model_id=#{gatewayModelId} AND upstream_model_name=#{upstreamModelName}
                AND api_key_id IS NOT DISTINCT FROM #{apiKeyId} AND turn_id IS NOT DISTINCT FROM #{turnId}
                AND usage_purpose=#{usagePurpose} AND attempt_state='reserved'
            """)
    int finish(GwUsageLogEntity entity);

    /** 跨周期未决占用独立统计，重置只作用于已结账。 */
    @Select("""
            WITH boundary AS (
              SELECT date_trunc('day',statement_timestamp(),'Asia/Shanghai') AS today,
                     date_trunc('month',statement_timestamp(),'Asia/Shanghai') AS month_start,
                     (SELECT max(reviewed_at) FROM gateway.gw_usage_reset_request
                      WHERE organization_id=#{org} AND user_id=#{user} AND status='approved') AS reset_at
            ), charges AS (
              SELECT create_time>=today AS daily, prompt_tokens::bigint+completion_tokens AS tokens,
                     coalesce(settled_cost,estimated_cost) AS cost, false AS missing_tokens,
                     (cost_state IN ('unpriced','unmetered','unverified') AND estimated_cost=0) AS missing_price
              FROM gateway.gw_usage_log, boundary
              WHERE organization_id=#{org} AND user_id=#{user} AND attempt_state='settled'
                AND create_time>=greatest(month_start,reset_at)
              UNION ALL
              SELECT true, reserved_tokens, reserved_cost, reserved_tokens=0, reserved_cost=0
              FROM gateway.gw_usage_log
              WHERE organization_id=#{org} AND user_id=#{user} AND attempt_state IN ('reserved','unknown')
            )
            SELECT coalesce(sum(tokens) FILTER (WHERE daily),0)::bigint AS day_tokens,
                   coalesce(sum(tokens),0)::bigint AS month_tokens,
                   coalesce(sum(cost) FILTER (WHERE daily),0) AS day_cost, coalesce(sum(cost),0) AS month_cost,
                   coalesce(bool_or(missing_tokens),false) AS pending_without_limit,
                   coalesce(bool_or(missing_price),false) AS month_price_missing,
                   coalesce(bool_or(missing_price AND daily),false) AS day_price_missing FROM charges
            """)
    Budget budget(@Param("org") String organizationId, @Param("user") String userId);

    /** 用量未知不能用零替代，硬限额判断须同时读缺失标志。 */
    record Budget(long dayTokens, long monthTokens, BigDecimal dayCost, BigDecimal monthCost,
                  boolean pendingWithoutLimit, boolean monthPriceMissing, boolean dayPriceMissing) {}
}
