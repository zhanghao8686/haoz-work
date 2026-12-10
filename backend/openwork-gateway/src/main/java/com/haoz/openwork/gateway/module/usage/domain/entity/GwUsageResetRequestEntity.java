package com.haoz.openwork.gateway.module.usage.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 成员额度重置与提额审批申请实体，对应 gateway.gw_usage_reset_request 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("gateway.gw_usage_reset_request")
public class GwUsageResetRequestEntity {

    /**
     * 申请记录主键 ID（urr_ 开头）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 提交申请的成员 ID
     */
    private String userId;

    /**
     * 员工填写的申请原因说明
     */
    private String reason;

    /**
     * 审批状态：pending 待审批 / approved 已通过 / rejected 已驳回
     */
    private String status;

    /**
     * 审批人 ID
     */
    private String reviewerId;

    /**
     * 管理员审批备注
     */
    private String reviewNote;

    /**
     * 审批完成时间
     */
    private LocalDateTime reviewedAt;

    /**
     * 提交时间
     */
    private LocalDateTime createTime;
}
