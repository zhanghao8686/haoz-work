package com.haoz.openwork.gateway.module.usage.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 额度重置/提额审批申请返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwResetRequestVO {

    /**
     * 申请记录唯一 ID（urr_ 开头）
     */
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
     * 申请原因说明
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
     * 审批备注
     */
    private String reviewNote;

    /**
     * 审批完成时间
     */
    private LocalDateTime reviewedAt;

    /**
     * 申请提交时间
     */
    private LocalDateTime createTime;
}
