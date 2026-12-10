package com.haoz.openwork.den.module.resource.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 组织受管资源（Skills/Plugins/MCP/Prompts）新增或更新入参（POST /v1/org/resources）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenUpsertResourceForm {

    private String resourceType;

    private String resourceKey;

    private String name;

    private String version;

    private Map<String, Object> payload;

    private String secret;

    private Boolean enabled = Boolean.TRUE;
}
