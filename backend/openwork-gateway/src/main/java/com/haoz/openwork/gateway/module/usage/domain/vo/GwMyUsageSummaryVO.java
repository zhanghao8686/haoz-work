package com.haoz.openwork.gateway.module.usage.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 员工近 N 天用量汇总与明细返回对象（GET /v1/gateway/usage/me）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwMyUsageSummaryVO {
    /** 本人用量不包含后台核对权限。 */
    private boolean canReconcile;
    private boolean moreAttempts;
    private long unverifiedCosts;
    private long pendingAttempts;

    /**
     * 统计的天数范围（如 7 天、30 天）
     */
    private Integer days;

    /**
     * 周期内总调用次数
     */
    private Long totalRequests;

    /**
     * 周期内累计输入 Token 数
     */
    private Long totalPromptTokens;

    /**
     * 周期内累计输出 Token 数
     */
    private Long totalCompletionTokens;

    /**
     * 周期内累计缓存读取 Token 数
     */
    private Long totalCacheReadTokens;

    /**
     * 周期内累计总 Token 数（输入 + 输出）
     */
    private Long totalTokens;

    /**
     * 周期内累计估算总费用
     */
    private BigDecimal totalEstimatedCost;

    /**
     * 周期内平均响应耗时（毫秒）
     */
    private Integer avgLatencyMs;

    /**
     * 周期内请求成功率（0-100）
     */
    private Double successRate;

    /**
     * 按天汇总时间序列（GMT+8，连续补齐空天）
     */
    private List<GwDailyUsageVO> dailySeries;

    /**
     * 按可读模型分组的用量与分日趋势
     */
    private List<GwModelUsageVO> modelSeries;

    /**
     * 最近的调用明细列表
     */
    private List<GwUsageRecordVO> records;
}
