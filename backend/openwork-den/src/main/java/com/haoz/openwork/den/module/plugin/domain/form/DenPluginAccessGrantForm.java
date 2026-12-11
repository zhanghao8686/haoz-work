package com.haoz.openwork.den.module.plugin.domain.form;

import lombok.Data;

/**
 * 插件授权入参（POST /v1/plugins/{pluginId}/access）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenPluginAccessGrantForm {

    /**
     * 授权主体类型（user 成员 / role 角色）
     */
    private String subjectType;

    /**
     * 主体标识（员工 userId 或角色名如 member/admin）
     */
    private String subjectId;
}
