package com.haoz.openwork.den.module.mcp.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * MCP 连接连通性测试结果返回对象（POST /v1/mcp-connections/{id}/check）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMcpCheckVO {

    /**
     * 连接 ID
     */
    private String connectionId;

    /**
     * 是否连通可用
     */
    private boolean reachable;

    /**
     * 目标返回 HTTP 状态码（网络失败为 0）
     */
    private int httpStatus;

    /**
     * 探测耗时（毫秒）
     */
    private long latencyMs;

    /**
     * 诊断提示
     */
    private String message;
}
