package com.haoz.openwork.den.module.gateway.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetRequestForm;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetReviewForm;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageLimitsVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageSummaryVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwResetRequestVO;
import com.haoz.openwork.gateway.module.usage.service.GwUsageMeteringService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 员工个人 AI 网关用量查询、额度状态查看与提额申请审批接口（供客户端与组织管理员调用）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/v1/gateway")
@RequiredArgsConstructor
public class DenGatewayUsageController {

    private final GwUsageMeteringService meteringService;

    /**
     * 查询当前员工的日/月额度上限与实时已用进度。
     */
    @GetMapping("/usage-limits/me")
    public GwMyUsageLimitsVO getMyUsageLimits() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return meteringService.getMyUsageLimits(ctx.getOrganizationId(), ctx.getUserId());
    }

    /**
     * 查询当前员工近 N 天的 Token 消耗汇总与调用明细（默认 7 天）。
     */
    @GetMapping("/usage/me")
    public GwMyUsageSummaryVO getMyUsage(@RequestParam(value = "days", defaultValue = "7") int days) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return meteringService.getMyUsageSummary(ctx.getOrganizationId(), ctx.getUserId(), days);
    }

    /**
     * 员工在额度用完时提交重置或提额申请。
     */
    @PostMapping("/usage-limit-reset-requests")
    public GwResetRequestVO submitResetRequest(@RequestBody(required = false) GwResetRequestForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        String reason = form != null ? form.getReason() : null;
        return meteringService.submitResetRequest(ctx.getOrganizationId(), ctx.getUserId(), reason);
    }

    /**
     * 组织管理员审批员工的提额/重置申请（审批通过后立即清零周期计数并恢复放行）。
     */
    @PostMapping("/usage-limit-reset-requests/{id}/review")
    public GwResetRequestVO reviewResetRequest(
            @PathVariable("id") String requestId,
            @RequestBody(required = false) GwResetReviewForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可审批提额申请");
        }
        return meteringService.reviewResetRequest(ctx.getOrganizationId(), requestId, ctx.getUserId(), form);
    }
}
