package com.haoz.openwork.gateway.module.proxy.service;

import java.math.BigDecimal;

/**
 * 上游单次尝试的预占与结算边界。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface GwUsageRecorder {

    /** 供应方返回非整数、负数或溢出时，保留未知标记，不作零用量结算。 */
    static int tokens(com.fasterxml.jackson.databind.JsonNode value) {
        return value != null && value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0
                ? value.intValue() : -1;
    }

    /** 返回 false 表示已存在，调用方不得重复发出。 */
    boolean reserve(Attempt attempt);

    /** 仅首次终结预占有效，迟到回执不得覆盖。 */
    boolean finish(Attempt attempt, String state);

    /** 最大计费用量来自受信上游约定，不从客户端读取。 */
    record Attempt(UsageEvent event, String purpose, String turnId, long maxTokens) {
        /** 沿用同一尝试的归属和价格，填入实际响应。 */
        public Attempt response(int status, int input, int output, int cached, int latency, Integer ttft) {
            return new Attempt(new UsageEvent(event.requestId(), event.organizationId(), event.userId(), event.apiKeyId(),
                    event.providerId(), event.gatewayModelId(), event.upstreamModelName(), status, input, output, cached,
                    event.inputPricePerMillion(), event.outputPricePerMillion(), latency, ttft), purpose, turnId, maxTokens);
        }
    }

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
