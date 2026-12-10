package com.haoz.openwork.gateway.module.quota.domain.form;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 配置组织默认或成员专属额度策略的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwQuotaPolicyForm {

    /**
     * 每日最大可用 Token 数（为空表示不限制）
     */
    private Long dailyTokenLimit;

    /**
     * 每月最大可用 Token 数（为空表示不限制）
     */
    private Long monthlyTokenLimit;

    /**
     * 每日最大费用上限（为空表示不限制）
     */
    private BigDecimal dailyCostLimit;

    /**
     * 每月最大费用上限（为空表示不限制）
     */
    private BigDecimal monthlyCostLimit;

    /**
     * 每分钟最大请求次数（RPM，默认 60）
     */
    private Integer rpmLimit = 60;
}
