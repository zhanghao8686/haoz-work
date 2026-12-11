package com.haoz.openwork.den.module.mcp.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 保存 MCP 组织共享凭据或成员个人凭据入参。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenMcpCredentialSaveForm {

    /**
     * API Key 或 Bearer Token 明文（写入后 AES-256-GCM 加密存库）
     */
    private String apiKey;

    /**
     * 可选：自定义请求头键值对（如 X-API-Key 等，一并加密存库）
     */
    private Map<String, String> headers;
}
