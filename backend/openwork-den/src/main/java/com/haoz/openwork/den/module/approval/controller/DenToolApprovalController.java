package com.haoz.openwork.den.module.approval.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalCreateForm;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalDecisionForm;
import com.haoz.openwork.den.module.approval.domain.vo.DenToolApprovalVO;
import com.haoz.openwork.den.module.approval.service.DenToolApprovalService;
import com.haoz.openwork.den.module.approval.domain.vo.DenClientToolApprovalVO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 高危工具调用集中审批客户端协议接口（/v1/tool-approvals/**）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@RestController
@RequestMapping("/v1/tool-approvals")
@RequiredArgsConstructor
public class DenToolApprovalController {

    private final DenToolApprovalService approvalService;

    /**
     * 查询工具审批列表（普通成员看自己申请，组织管理员看全组织）。
     */
    @Operation(summary = "按组织和申请人身份查询工具审批")
    @GetMapping
    public Map<String, List<?>> listApprovals(
            @RequestParam(value = "status", required = false) String status) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        boolean isAdmin = "owner".equals(ctx.getRole()) || "admin".equals(ctx.getRole());
        List<DenToolApprovalVO> items = approvalService.listApprovals(
                ctx.getOrganizationId(), ctx.getUserId(), isAdmin, status);
        var summaries = items.stream()
                .filter(item -> !"expired".equals(item.getStatus()))
                .map(item -> DenClientToolApprovalVO.from(item, ctx.getUserId(), isAdmin)).toList();
        return Map.of("approvals", items, "items", summaries);
    }

    /**
     * 发起高危工具调用审批申请。
     */
    @Operation(summary = "申请一次工具调用")
    @PostMapping
    public DenClientToolApprovalVO createApproval(@RequestBody DenToolApprovalCreateForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        var created = approvalService.createApproval(ctx.getOrganizationId(), ctx.getUserId(), form);
        return DenClientToolApprovalVO.from(created, ctx.getUserId(), false);
    }

    /**
     * 组织管理员审批通过或驳回工具调用申请。
     */
    @Operation(summary = "批准一次或拒绝工具调用")
    @PostMapping("/{approvalId}/decision")
    public Object decide(
            @PathVariable("approvalId") String approvalId,
            @RequestBody DenToolApprovalDecisionForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可审批高危工具调用");
        }
        var result = approvalService.decide(ctx.getOrganizationId(), approvalId, form, ctx.getUserId());
        // 历史调用方仍按 approved / rejected 解读结果。
        return switch (form.getDecision().trim().toLowerCase(java.util.Locale.ROOT)) {
            case "approved", "rejected" -> result;
            default -> DenClientToolApprovalVO.from(result, ctx.getUserId(), true);
        };
    }

    /** 仅原申请人可以核销一次与申请完全相同的调用。 */
    @Operation(summary = "核销单次工具批准")
    @PostMapping("/{approvalId}/consume")
    public DenClientToolApprovalVO consume(@PathVariable("approvalId") String approvalId, @RequestBody DenToolApprovalCreateForm call) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        var result = approvalService.consume(ctx.getOrganizationId(), approvalId, ctx.getUserId(), call);
        return DenClientToolApprovalVO.from(result, ctx.getUserId(), false);
    }
}
