package com.haoz.openwork.den.module.approval.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 高危工具调用审批单返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenToolApprovalVO {

    /**
     * 审批单主键 ID（tap_ 前缀）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 申请人用户 ID
     */
    private String requesterUserId;

    /**
     * 会话 ID
     */
    private String sessionId;

    /**
     * 工具名称
     */
    private String toolName;

    /**
     * 参数摘要
     */
    private Map<String, Object> arguments;

    /**
     * 申请原因
     */
    private String reason;

    /**
     * 审批状态（pending / approved / rejected / expired）
     */
    private String status;

    /**
     * 审批人 ID
     */
    private String reviewerUserId;

    /**
     * 审批备注
     */
    private String reviewNote;

    /**
     * 审批完成时间
     */
    private LocalDateTime reviewedAt;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
