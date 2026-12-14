package com.haoz.openwork.gateway.module.usage.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 按可读模型分组的用量汇总及分日序列（用于 DeepSeek 风格按模型双图拆解）。
 *
 * @author haoz
 * @date 2026-12-14
 */
@Data
@Builder
public class GwModelUsageVO {

    /**
     * 模型唯一键（优先使用可读模型名，兼容内部网关模型 ID）
     */
    private String modelKey;

    /**
     * 可读模型名称（如 deepseek-flash）
     */
    private String modelName;

    /**
     * 上游提供商名称（如 DeepSeek）
     */
    private String providerName;

    /**
     * 区间总请求数
     */
    private Long requests;

    /**
     * 区间输入 Token 数
     */
    private Long promptTokens;

    /**
     * 区间输出 Token 数
     */
    private Long completionTokens;

    /**
     * 区间总 Token 数
     */
    private Long totalTokens;

    /**
     * 区间估算费用（USD）
     */
    private BigDecimal estimatedCost;

    /**
     * 平均响应耗时（毫秒）
     */
    private Integer avgLatencyMs;

    /**
     * 按天拆分序列（与外层日期轴一致）
     */
    private List<GwDailyUsageVO> daily;
}
