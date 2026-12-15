package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.common.context.DenRequestContext;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 内置企业知识库 MCP 工具扩展点（供 Phase 3 智能问数 bi_query 等工具按需挂载到 /v1/kb/mcp）。
 *
 * @author haoz
 * @date 2026-12-15
 */
public interface KbMcpToolExtension {

    /**
     * 返回当前扩展点暴露的 MCP 工具定义列表。
     */
    List<Map<String, Object>> listTools(DenRequestContext context);

    /**
     * 尝试执行指定名称的 MCP 工具；若不属于本扩展点则返回 Optional.empty()。
     */
    Optional<Map<String, Object>> tryCallTool(String toolName, Map<String, Object> arguments, DenRequestContext context);
}
