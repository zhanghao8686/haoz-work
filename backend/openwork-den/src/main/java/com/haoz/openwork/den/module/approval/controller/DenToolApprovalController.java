package com.haoz.openwork.den.module.approval.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalCreateForm;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalDecisionForm;
import com.haoz.openwork.den.module.approval.domain.vo.DenToolApprovalVO;
import com.haoz.openwork.den.module.approval.service.DenToolApprovalService;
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
    @GetMapping
    public Map<String, List<DenToolApprovalVO>> listApprovals(
            @RequestParam(value = "status", required = false) String status) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        boolean isAdmin = "owner".equals(ctx.getRole()) || "admin".equals(ctx.getRole());
        List<DenToolApprovalVO> items = approvalService.listApprovals(
                ctx.getOrganizationId(), ctx.getUserId(), isAdmin, status);
        return Map.of("approvals", items, "items", items);
    }

    /**
     * 发起高危工具调用审批申请。
     */
    @PostMapping
    public DenToolApprovalVO createApproval(@RequestBody DenToolApprovalCreateForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return approvalService.createApproval(ctx.getOrganizationId(), ctx.getUserId(), form);
    }

    /**
     * 组织管理员审批通过或驳回工具调用申请。
     */
    @PostMapping("/{approvalId}/decision")
    public DenToolApprovalVO decide(
            @PathVariable("approvalId") String approvalId,
            @RequestBody DenToolApprovalDecisionForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可审批高危工具调用");
        }
        return approvalService.decide(ctx.getOrganizationId(), approvalId, form, ctx.getUserId());
    }
}
