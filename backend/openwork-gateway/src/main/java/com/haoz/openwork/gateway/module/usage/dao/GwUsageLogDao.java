package com.haoz.openwork.gateway.module.usage.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.gateway.module.usage.domain.entity.GwUsageLogEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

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
                estimated_cost, latency_ms, ttft_ms, create_time
            ) VALUES (
                #{requestId}, #{organizationId}, #{userId}, #{apiKeyId}, #{providerId},
                #{gatewayModelId}, #{upstreamModelName}, #{httpStatus},
                #{promptTokens}, #{completionTokens}, #{cacheReadTokens},
                #{estimatedCost}, #{latencyMs}, #{ttftMs}, #{createTime}
            )
            ON CONFLICT (request_id) DO NOTHING
            """)
    int insertIdempotent(GwUsageLogEntity entity);
}
