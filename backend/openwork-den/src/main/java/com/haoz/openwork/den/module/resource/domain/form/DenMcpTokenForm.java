package com.haoz.openwork.den.module.resource.domain.form;

import lombok.Data;

import java.util.List;

/**
 * 短时 MCP 访问令牌签发入参（POST /v1/mcp/token）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenMcpTokenForm {

    private List<String> scopes;
}
