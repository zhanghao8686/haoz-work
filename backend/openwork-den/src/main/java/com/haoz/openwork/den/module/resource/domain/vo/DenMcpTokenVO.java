package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 短时 MCP 访问令牌返回对象（POST /v1/mcp/token）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMcpTokenVO {

    /**
     * 签名后的短时 JWT 令牌（默认 15 分钟后过期）
     */
    private String token;

    /**
     * 令牌过期的 UTC 时间（ISO-8601 格式）
     */
    private String expiresAt;

    /**
     * 令牌绑定的组织 ID
     */
    private String organizationId;

    /**
     * 令牌拥有的权限范围列表
     */
    private List<String> scopes;

    /**
     * 令牌允许访问的目标 MCP 资源标识
     */
    private String resource;
}
