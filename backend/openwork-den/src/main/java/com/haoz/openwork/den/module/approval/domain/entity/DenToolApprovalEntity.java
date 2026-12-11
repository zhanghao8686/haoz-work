package com.haoz.openwork.den.module.approval.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 高危工具调用集中审批实体（对应 den.den_tool_approval）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "den.den_tool_approval", autoResultMap = true)
public class DenToolApprovalEntity {

    /**
     * 审批单主键 ID（tap_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 发起请求的员工用户 ID
     */
    private String requesterUserId;

    /**
     * 关联会话 ID
     */
    private String sessionId;

    /**
     * 申请调用的工具名称
     */
    private String toolName;

    /**
     * 工具调用参数摘要 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String argumentsJson;

    /**
     * 申请原因或风险说明
     */
    private String reason;

    /**
     * 审批状态（pending 待审 / approved 通过 / rejected 驳回 / expired 过期）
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
     * 审批超时时间
     */
    private LocalDateTime expiresAt;

    /**
     * 审批完成时间
     */
    private LocalDateTime reviewedAt;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
