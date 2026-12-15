package com.haoz.openwork.den.module.bi.service;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.den.module.kb.service.KbMcpToolExtension;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 将企业智能问数（bi_query）挂载到内置 /v1/kb/mcp 工具列表，让桌面客户端对话直接调用受控只读问数。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Component
@RequiredArgsConstructor
public class BiMcpToolExtension implements KbMcpToolExtension {

    private final BiQueryService biQueryService;

    @Override
    public List<Map<String, Object>> listTools(DenRequestContext context) {
        List<Map<String, Object>> datasources = biQueryService.listDatasources(context.getOrganizationId());
        if (datasources.isEmpty()) {
            return List.of();
        }
        return List.of(Map.of(
                "name", "bi_query",
                "description", "基于企业已审核指标口径与只读业务数据源执行自然语言问数（仅允许只读 SELECT，自动限 200 行并推荐图表类型）。",
                "inputSchema", Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "question", Map.of("type", "string", "description", "自然语言数据查询问题，如：统计近 6 个月华东区净销售额"),
                                "datasourceId", Map.of("type", "string", "description", "可选，目标数据源 ID，留空默认使用第一个启用数据源")),
                        "required", List.of("question"))));
    }

    @Override
    public Optional<Map<String, Object>> tryCallTool(String toolName, Map<String, Object> arguments, DenRequestContext context) {
        if (!"bi_query".equals(toolName)) {
            return Optional.empty();
        }
        String question = arguments.get("question") == null ? "" : String.valueOf(arguments.get("question")).trim();
        Long dsId = null;
        if (arguments.get("datasourceId") != null && !String.valueOf(arguments.get("datasourceId")).isBlank()) {
            dsId = Long.parseLong(String.valueOf(arguments.get("datasourceId")).trim());
        } else {
            List<Map<String, Object>> datasources = biQueryService.listDatasources(context.getOrganizationId());
            if (!datasources.isEmpty()) {
                dsId = Long.parseLong(String.valueOf(datasources.get(0).get("id")));
            }
        }
        if (dsId == null) {
            return Optional.of(Map.of("error", "当前组织尚未配置任何只读业务数据源"));
        }
        return Optional.of(biQueryService.askNaturalLanguage(
                context.getOrganizationId(), dsId, question, context.getUserId()));
    }
}
