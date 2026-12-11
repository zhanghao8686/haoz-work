package com.haoz.openwork.den.module.approval.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 发起高危工具调用审批入参（POST /v1/tool-approvals）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenToolApprovalCreateForm {

    /**
     * 关联会话 ID
     */
    private String sessionId;

    /**
     * 申请调用的工具名（如 shell_exec / prod_db_write）
     */
    private String toolName;

    /**
     * 工具参数摘要（已脱敏）
     */
    private Map<String, Object> arguments;

    /**
     * 申请说明
     */
    private String reason;
}
