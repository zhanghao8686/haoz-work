package com.haoz.openwork.gateway.module.usage.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 单次模型调用计量明细返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwUsageRecordVO {
    private String turnId;
    private String usagePurpose;
    private String attemptState;
    private String costState;
    private Long reservedTokens;
    private BigDecimal reservedCost;
    private BigDecimal settledCost;
    private boolean reviewable;

    /**
     * 请求追踪 ID
     */
    private String requestId;

    /**
     * 发起调用的成员 ID
     */
    private String userId;

    /**
     * 上游提供商 ID
     */
    private String providerId;

    /**
     * 上游提供商名称（如 DeepSeek）
     */
    private String providerName;

    /**
     * 使用的网关模型别名（gwm_*）
     */
    private String gatewayModelId;

    /**
     * 上游模型名称（如 deepseek-flash）
     */
    private String upstreamModelName;

    /**
     * 可读模型展示名称（优先目录展示名，其次上游模型名）
     */
    private String modelDisplayName;

    /**
     * 上游返回的 HTTP 状态码
     */
    private Integer httpStatus;

    /**
     * 输入 Token 数
     */
    private Integer promptTokens;

    /**
     * 输出 Token 数
     */
    private Integer completionTokens;

    /**
     * 缓存命中读取 Token 数
     */
    private Integer cacheReadTokens;

    /**
     * 本次调用的估算费用
     */
    private BigDecimal estimatedCost;

    /**
     * 本次请求总耗时（毫秒）
     */
    private Integer latencyMs;

    /**
     * 首帧返回耗时（毫秒）
     */
    private Integer ttftMs;

    /**
     * 调用发生时间
     */
    private LocalDateTime createTime;
}
