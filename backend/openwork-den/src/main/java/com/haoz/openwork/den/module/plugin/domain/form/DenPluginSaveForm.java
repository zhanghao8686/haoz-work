package com.haoz.openwork.den.module.plugin.domain.form;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 新建或更新企业受管插件入参。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenPluginSaveForm {

    /**
     * 所属内部插件市场 ID（可选）
     */
    private String marketplaceId;

    /**
     * 组织内唯一插件标识（如 code-reviewer）
     */
    private String slug;

    /**
     * 插件展示名称
     */
    private String name;

    /**
     * 插件功能说明
     */
    private String description;

    /**
     * 版本号（默认 1.0.0）
     */
    private String version;

    /**
     * 插件清单 JSON（Skills / Commands / Prompts 定义）
     */
    private Map<String, Object> manifest;

    /**
     * 受管配置对象列表
     */
    private List<Map<String, Object>> configObjects;

    /**
     * 绑定的受管 MCP 连接 ID 列表
     */
    private List<String> mcpConnectionIds;

    /**
     * 访问策略（org_all 全员可见 / restricted 按授权可见）
     */
    private String accessMode;
}
