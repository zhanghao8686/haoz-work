package com.haoz.openwork.gateway.module.usage.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 网关调用与 Token 计量明细实体，对应 gateway.gw_usage_log 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("gateway.gw_usage_log")
public class GwUsageLogEntity {

    /**
     * 计量记录自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 幂等请求追踪 ID（重复投递不重复记账）
     */
    private String requestId;

    private String turnId;
    private String usagePurpose;
    private String attemptState;
    private String costState;
    private Long reservedTokens;
    private BigDecimal reservedCost;
    private BigDecimal settledCost;
    private String settlementRef;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 发起调用的成员 ID
     */
    private String userId;

    /**
     * 使用的网关密钥 ID
     */
    private String apiKeyId;

    /**
     * 上游提供商 ID
     */
    private String providerId;

    /**
     * 请求使用的网关模型别名（gwm_*）
     */
    private String gatewayModelId;

    /**
     * 实际调用的上游真实模型名称
     */
    private String upstreamModelName;

    /**
     * 上游返回的 HTTP 状态码
     */
    private Short httpStatus;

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
     * 按目录单价计算的估算费用
     */
    private BigDecimal estimatedCost;

    /**
     * 请求总耗时（毫秒）
     */
    private Integer latencyMs;

    /**
     * 首帧返回耗时（毫秒，非流式可为空）
     */
    private Integer ttftMs;

    /**
     * 调用发生时间
     */
    private LocalDateTime createTime;
}
