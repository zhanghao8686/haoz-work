package com.haoz.openwork.gateway.module.usage.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 员工个人当前额度与已用进度返回对象（GET /v1/gateway/usage-limits/me）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwMyUsageLimitsVO {

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 当前员工 ID
     */
    private String userId;

    /**
     * 每日 Token 上限（为空表示不限制）
     */
    private Long dailyTokenLimit;

    /**
     * 今日已消耗 Token 数
     */
    private Long dailyTokensUsed;

    /**
     * 每月 Token 上限（为空表示不限制）
     */
    private Long monthlyTokenLimit;

    /**
     * 本月已消耗 Token 数
     */
    private Long monthlyTokensUsed;

    /**
     * 每日费用上限（为空表示不限制）
     */
    private BigDecimal dailyCostLimit;

    /**
     * 今日已产生估算费用
     */
    private BigDecimal dailyCostUsed;

    /**
     * 每月费用上限（为空表示不限制）
     */
    private BigDecimal monthlyCostLimit;

    /**
     * 本月已产生估算费用
     */
    private BigDecimal monthlyCostUsed;

    /**
     * 每分钟最大请求数（RPM）
     */
    private Integer rpmLimit;

    /**
     * 当前是否已达到日/月限额被阻断（true=已超限）
     */
    private Boolean blocked;
}
