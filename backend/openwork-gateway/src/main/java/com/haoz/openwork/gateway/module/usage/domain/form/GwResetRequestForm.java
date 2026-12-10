package com.haoz.openwork.gateway.module.usage.domain.form;

import lombok.Data;

/**
 * 员工提交额度重置或提额申请的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwResetRequestForm {

    /**
     * 申请提额或重置额度的原因说明
     */
    private String reason;
}
