package com.haoz.openwork.den.module.approval.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.ZoneId;

/**
 * 员工端审批摘要。集中申请没有自动化运行或第三方连接，不返回参数、结果及审批备注。
 *
 * @author haoz
 * @date 2026-12-27
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record DenClientToolApprovalVO(String id, Context context, String runId, String connectionId,
                                      String connectionName, String toolName, String toolTitle,
                                      String status, String createdAt, String requesterUserId, boolean canDecide) {

    /** 普通会话的上下文编号和名称在协议中必须显式为 null。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Context(String kind, String id, String label) {
    }

    /** 只在员工端翻译状态，保留管理端与持久化状态。 */
    public static DenClientToolApprovalVO from(DenToolApprovalVO row, String viewer, boolean admin) {
        String status = switch (row.getStatus()) {
            case "approved" -> "allowed_once";
            case "rejected" -> "denied";
            case "pending", "used" -> row.getStatus();
            default -> throw new IllegalArgumentException("不支持的工具审批状态");
        };
        boolean canDecide = admin && "pending".equals(status) && !row.getRequesterUserId().equals(viewer);
        String createdAt = row.getCreateTime().atZone(ZoneId.systemDefault()).toInstant().toString();
        return new DenClientToolApprovalVO(row.getId(), new Context("chat", null, null), null, "local",
                "组织工具", row.getToolName(), row.getToolName(), status, createdAt, row.getRequesterUserId(), canDecide);
    }
}
