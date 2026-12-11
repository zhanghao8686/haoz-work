package com.haoz.openwork.den.module.mcp.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * MCP 连接列表返回对象（GET /v1/mcp-connections）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMcpConnectionListVO {

    /**
     * 兼容 connections 字段的 MCP 连接列表
     */
    private List<DenMcpConnectionVO> connections;

    /**
     * 兼容 mcpConnections 字段的 MCP 连接列表
     */
    private List<DenMcpConnectionVO> mcpConnections;
}
