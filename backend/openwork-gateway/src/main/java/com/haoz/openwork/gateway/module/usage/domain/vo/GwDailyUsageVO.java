package com.haoz.openwork.gateway.module.usage.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 按天汇总的 AI 网关用量时间序列节点（按 GMT+8 自然日对齐）。
 *
 * @author haoz
 * @date 2026-12-14
 */
@Data
@Builder
public class GwDailyUsageVO {

    /**
     * 日期（yyyy-MM-dd，GMT+8）
     */
    private String date;

    /**
     * 当日 API 请求次数
     */
    private Long requests;

    /**
     * 当日输入 Token 数
     */
    private Long promptTokens;

    /**
     * 当日输出 Token 数
     */
    private Long completionTokens;

    /**
     * 当日总 Token 数
     */
    private Long totalTokens;

    /**
     * 当日估算费用（USD）
     */
    private BigDecimal estimatedCost;
}
