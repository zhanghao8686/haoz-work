package com.haoz.openwork.den.module.mcp.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * MCP 端点能力探测结果返回对象（POST /v1/mcp-connections/discover）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMcpDiscoverVO {

    /**
     * 目标端点是否可达
     */
    private boolean reachable;

    /**
     * 探测到的 HTTP 状态码
     */
    private int httpStatus;

    /**
     * 推荐传输协议（streamable_http / sse）
     */
    private String transportType;

    /**
     * 是否检测到 OAuth 认证要求（如 401 WWW-Authenticate 或 .well-known 元数据）
     */
    private boolean oauthDetected;

    /**
     * 探测到的 OAuth 元数据（若存在）
     */
    private Map<String, Object> oauthMetadata;

    /**
     * 探测摘要说明
     */
    private String message;
}
