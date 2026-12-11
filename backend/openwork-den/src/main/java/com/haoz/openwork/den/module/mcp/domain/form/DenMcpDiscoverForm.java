package com.haoz.openwork.den.module.mcp.domain.form;

import lombok.Data;

/**
 * 探测 MCP 服务端点能力入参（POST /v1/mcp-connections/discover）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenMcpDiscoverForm {

    /**
     * 待探测的 MCP 服务端点 URL
     */
    private String endpointUrl;
}
