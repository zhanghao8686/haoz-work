package com.haoz.openwork.den.module.policy.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 发布组织新版本桌面安全策略入参（POST /v1/org/desktop-policy）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenPublishPolicyForm {

    private Boolean sandboxOnly = Boolean.FALSE;

    private Boolean allowLocalProviderKeys = Boolean.FALSE;

    private Map<String, Object> policy;
}
