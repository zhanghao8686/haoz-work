package net.lab1024.sa.admin.module.business.openwork.service;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenAuditFacade;
import com.haoz.openwork.gateway.api.GatewayUsageFacade;
import com.haoz.openwork.gateway.api.GatewayUsageFacade.Outcome;
import com.haoz.openwork.gateway.api.GatewayUsageFacade.Receipt;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Set;

/** 仅凭提额权限不允许核对费用；组织资格由部署方独立配置，默认为空。 */
@Service
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "openwork.gateway.reconciliation")
public class AdminUsageReviewService {
    private final DenAuditFacade audit;
    private final GatewayUsageFacade usage;
    @Setter private Set<String> reviewers = Set.of();

    /** 使用后台登录人的真实员工编号，不接受客户端传入的操作员。 */
    public boolean allowed(String org, Long employeeId) {
        return employeeId != null && reviewers.contains(org + ":" + employeeId);
    }

    /** 数据和审计同时生效，重复回执不再产生变更事件。 */
    @Transactional(rollbackFor = Exception.class)
    public Outcome reconcile(String org, String id, Long actor, Receipt receipt) {
        if (!allowed(org, actor)) throw DenApiException.forbidden("未获得该组织的费用核对资格");
        var outcome = usage.reconcile(org, id, receipt);
        if (outcome.changed()) {
            audit.record(org, "admin:" + actor, "gateway.usage.reconcile", "usage", id, Map.of(
                    "before", receipt.expectedState(), "after", outcome.attemptState(),
                    "costState", outcome.costState(), "settlementRef", receipt.settlementRef(),
                    "settledCost", outcome.settledCost(), "result", "success"));
        }
        return outcome;
    }
}
