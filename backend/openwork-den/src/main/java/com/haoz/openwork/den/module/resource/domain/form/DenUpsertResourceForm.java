package com.haoz.openwork.den.module.resource.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 管理员新增或修改组织受管资源（技能/插件/MCP/提示词模板）的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenUpsertResourceForm {

    /**
     * 资源类型：skill 技能 / plugin 插件 / mcp MCP服务 / prompt 提示词模板
     */
    private String resourceType;

    /**
     * 组织内唯一的资源英文标识（如 weekly-report）
     */
    private String resourceKey;

    /**
     * 给员工看到的中文/英文展示名称
     */
    private String name;

    /**
     * 资源版本号（默认 1.0.0）
     */
    private String version;

    /**
     * 资源的配置内容或模板正文（不要把密码/密钥放这里）
     */
    private Map<String, Object> payload;

    /**
     * 可选的关联密钥或令牌（入库会自动加密，查询时绝不返回明文）
     */
    private String secret;

    /**
     * 是否启用并下发给员工（true=启用，false=停用）
     */
    private Boolean enabled = Boolean.TRUE;
}
