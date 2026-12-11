package com.haoz.openwork.den.module.mcp.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 发起 MCP OAuth2 PKCE 授权返回对象（POST /v1/mcp-connections/{id}/connect/start）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMcpOAuthStartVO {

    /**
     * 引导员工打开的 OAuth2 授权页面地址
     */
    private String authUrl;

    /**
     * 防 CSRF 一次性 state 参数
     */
    private String state;

    /**
     * 授权流程有效期（秒）
     */
    private long expiresInSeconds;
}
