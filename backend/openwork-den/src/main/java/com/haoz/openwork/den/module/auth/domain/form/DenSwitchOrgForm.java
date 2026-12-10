package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 切换活跃组织请求表单（兼容 organizationId 或 organizationSlug）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenSwitchOrgForm {

    /**
     * 目标组织 ID
     */
    private String organizationId;

    /**
     * 目标组织唯一标识
     */
    private String organizationSlug;
}
