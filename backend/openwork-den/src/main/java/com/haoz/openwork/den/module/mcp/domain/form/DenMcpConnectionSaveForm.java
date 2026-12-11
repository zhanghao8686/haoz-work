package com.haoz.openwork.den.module.mcp.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 新建或更新企业受管 MCP 连接入参。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenMcpConnectionSaveForm {

    /**
     * 连接展示名称（如“企业 Jira MCP”）
     */
    private String name;

    /**
     * 组织内唯一标识（如 jira-mcp）
     */
    private String slug;

    /**
     * 传输类型（streamable_http / sse，默认 streamable_http）
     */
    private String transportType;

    /**
     * MCP 服务端点 URL
     */
    private String endpointUrl;

    /**
     * 鉴权模式（none / shared_api_key / member_api_key / member_oauth）
     */
    private String authMode;

    /**
     * OAuth2 客户端配置（如 authorizationUrl、tokenUrl、clientId、scope）
     */
    private Map<String, Object> oauthConfig;

    /**
     * OAuth 客户端密钥明文（可选，写入后加密存库，绝不回显）
     */
    private String oauthClientSecret;

    /**
     * 是否启用（默认 true）
     */
    private Boolean enabled;
}
