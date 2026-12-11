package com.haoz.openwork.den.module.mcp.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 常用企业 MCP 预设模板返回对象（GET /v1/mcp-connections/presets）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMcpPresetVO {

    /**
     * 预设唯一标识
     */
    private String slug;

    /**
     * 预设展示名称
     */
    private String name;

    /**
     * 推荐传输类型（streamable_http / sse）
     */
    private String transportType;

    /**
     * 默认示例端点 URL
     */
    private String endpointUrl;

    /**
     * 推荐鉴权模式
     */
    private String authMode;

    /**
     * 简要说明
     */
    private String description;
}
