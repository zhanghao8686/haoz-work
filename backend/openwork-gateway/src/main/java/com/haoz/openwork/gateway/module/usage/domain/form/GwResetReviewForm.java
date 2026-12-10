package com.haoz.openwork.gateway.module.usage.domain.form;

import lombok.Data;

/**
 * 管理员审批员工提额/重置申请的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwResetReviewForm {

    /**
     * 是否审批通过（true=通过并立即清零周期计数，false=驳回）
     */
    private Boolean approved = Boolean.TRUE;

    /**
     * 管理员填写的审批意见或备注
     */
    private String reviewNote;

    /**
     * 可选：顺便为该员工调高每日 Token 上限
     */
    private Long newDailyTokenLimit;

    /**
     * 可选：顺便为该员工调高每月 Token 上限
     */
    private Long newMonthlyTokenLimit;
}
