package com.haoz.openwork.gateway.api;

import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageSummaryVO;

import java.math.BigDecimal;

/** 后台用量和核对入口，不提供供应商账单或员工输入。 */
public interface GatewayUsageFacade {
    record Filter(String turnId, String requestId, String usagePurpose, String attemptState) {}
    record Receipt(String expectedState, String result, String settlementRef, BigDecimal settledCost,
                   Integer promptTokens, Integer completionTokens) {}
    record Outcome(String requestId, String attemptState, String costState, BigDecimal settledCost, boolean changed) {}

    /** 保持已结用量口径，筛选项仅作用于尝试明细。 */
    GwMyUsageSummaryVO attempts(String org, int days, Filter filter);

    /** 由后台核对流程在含审计的事务内调用。 */
    Outcome reconcile(String org, String requestId, Receipt receipt);
}
