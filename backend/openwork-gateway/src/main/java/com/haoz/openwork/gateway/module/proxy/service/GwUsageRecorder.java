package com.haoz.openwork.gateway.module.proxy.service;

import java.math.BigDecimal;

/**
 * 网关异步 Token 计量记录钩子（T6.3 实现幂等落库与 Redis 周期累加）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface GwUsageRecorder {

    /**
     * 异步记录一次推理调用的 Token 消耗与耗时。
     */
    void recordAsync(UsageEvent event);

    /**
     * 单次推理调用的计量事件数据。
     *
     * @param requestId              幂等请求追踪 ID
     * @param organizationId         所属组织 ID
     * @param userId                 发起成员 ID
     * @param apiKeyId               使用的网关密钥 ID
     * @param providerId             上游提供商 ID
     * @param gatewayModelId         请求的网关模型别名（gwm_*）
     * @param upstreamModelName      实际调用的上游模型名称
     * @param httpStatus             上游返回的 HTTP 状态码
     * @param promptTokens           输入 Token 数
     * @param completionTokens       输出 Token 数
     * @param cacheReadTokens        缓存读取 Token 数
     * @param inputPricePerMillion   每百万输入 Token 单价
     * @param outputPricePerMillion  每百万输出 Token 单价
     * @param latencyMs              请求总耗时（毫秒）
     * @param ttftMs                 首帧返回耗时（毫秒，非流式可为空）
     */
    record UsageEvent(
            String requestId,
            String organizationId,
            String userId,
            String apiKeyId,
            String providerId,
            String gatewayModelId,
            String upstreamModelName,
            int httpStatus,
            int promptTokens,
            int completionTokens,
            int cacheReadTokens,
            BigDecimal inputPricePerMillion,
            BigDecimal outputPricePerMillion,
            int latencyMs,
            Integer ttftMs
    ) {}
}
