package com.haoz.openwork.den.module.resource.domain.form;

import lombok.Data;

import java.util.List;

/**
 * 申请短时 MCP 访问令牌的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenMcpTokenForm {

    /**
     * 申请的权限范围列表（不传时默认 ["mcp:read", "mcp:write"]）
     */
    private List<String> scopes;
}
