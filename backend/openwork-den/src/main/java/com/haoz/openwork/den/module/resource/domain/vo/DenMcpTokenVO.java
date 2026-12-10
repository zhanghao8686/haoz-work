package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 短时 MCP 访问令牌响应视图（POST /v1/mcp/token），对齐 MIT 客户端 parseDenMcpToken。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMcpTokenVO {

    private String token;

    private String expiresAt;

    private String organizationId;

    private List<String> scopes;

    private String resource;
}
