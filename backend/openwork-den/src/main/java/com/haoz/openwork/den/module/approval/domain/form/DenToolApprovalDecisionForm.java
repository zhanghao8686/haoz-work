package com.haoz.openwork.den.module.approval.domain.form;

import lombok.Data;

/**
 * 审批高危工具调用请求入参（POST /v1/tool-approvals/{id}/decision）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenToolApprovalDecisionForm {

    /**
     * 审批结论（approved / rejected）
     */
    private String decision;

    /**
     * 审批备注说明
     */
    private String note;
}
