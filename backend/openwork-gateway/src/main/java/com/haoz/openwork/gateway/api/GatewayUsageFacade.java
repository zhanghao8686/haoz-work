package com.haoz.openwork.gateway.api;

import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageSummaryVO;

import java.math.BigDecimal;
import java.util.List;

/** 后台用量和核对入口，不提供供应商账单或员工输入。 */
public interface GatewayUsageFacade {
    record Filter(String turnId, String requestId, String usagePurpose, String attemptState) {}
    record Receipt(String expectedState, String result, String settlementRef, BigDecimal settledCost,
                   Integer promptTokens, Integer completionTokens) {}
    record Outcome(String requestId, String attemptState, String costState, BigDecimal settledCost, boolean changed) {}
    record AttemptSummary(String requestId, String usagePurpose, String attemptState, String costState,
                          String modelAlias, String model) {}

    /** 按组织和本人轮次取实际调用，不携带凭据或上游报文。 */
    List<AttemptSummary> turnAttempts(String org, String user, String turnId);

    /** 保持已结用量口径，筛选项仅作用于尝试明细。 */
    GwMyUsageSummaryVO attempts(String org, int days, Filter filter);

    /** 由后台核对流程在含审计的事务内调用。 */
    Outcome reconcile(String org, String requestId, Receipt receipt);
}
