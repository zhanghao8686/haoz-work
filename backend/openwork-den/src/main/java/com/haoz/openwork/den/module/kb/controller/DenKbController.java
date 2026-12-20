package com.haoz.openwork.den.module.kb.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbEmbeddingClient;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbMcpToolExtension;
import com.haoz.openwork.den.module.kb.service.KbRetrievalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 客户端企业知识库协议接口与内置标准 MCP Streamable HTTP 端点（/v1/kb/**）。
 * <p>
 * 全链路自动继承 {@link DenRequestContextHolder} 中的组织、角色与用户身份，严格执行权限预过滤。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@RestController
@RequestMapping("/v1/kb")
@RequiredArgsConstructor
public class DenKbController {

    private final KbBaseService kbBaseService;
    private final KbIngestionService kbIngestionService;
    private final KbRetrievalService kbRetrievalService;
    private final KbEmbeddingClient kbEmbeddingClient;
    private final List<KbMcpToolExtension> mcpToolExtensions;
    private final ObjectMapper objectMapper;

    /**
     * 获取当前员工有权限访问的知识库列表。
     */
    @GetMapping("/list")
    public Map<String, Object> listAuthorizedKbs() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        List<Map<String, Object>> items = kbBaseService.listAuthorizedKbsForClient(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole());
        return Map.of("items", items, "total", items.size());
    }

    /**
     * 获取指定知识库下已就绪的文档列表（先校验当前员工访问权限）。
     */
    @GetMapping("/{kbId}/documents")
    public Map<String, Object> listAuthorizedDocuments(@PathVariable("kbId") Long kbId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        List<Long> allowed = kbBaseService.resolveAuthorizedKbIds(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), List.of(kbId), false);
        if (!allowed.contains(kbId)) {
            throw DenApiException.notFound("知识库不存在或无权访问");
        }
        List<Map<String, Object>> docs = kbIngestionService.listDocuments(
                ctx.getOrganizationId(), kbId, null, "ready");
        return Map.of("items", docs, "total", docs.size());
    }

    /**
     * 成员侧权限感知混合检索接口。
     */
    @PostMapping("/search")
    public Map<String, Object> search(@RequestBody(required = false) Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        Map<String, Object> safeBody = body != null ? body : Map.of();
        String query = safeBody.get("query") == null ? "" : String.valueOf(safeBody.get("query")).trim();
        int topK = safeBody.get("topK") instanceof Number n ? n.intValue() : 5;
        List<Long> kbIds = safeBody.containsKey("kbIds") ? parseLongList(safeBody.get("kbIds")) : null;
        return kbRetrievalService.searchForMember(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), query, kbIds, topK, false);
    }

    /**
     * 客户端知识库带原文出处的 SSE 流式 RAG 问答。
     */
    @PostMapping(value = "/ask", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter ask(@RequestBody(required = false) Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        Map<String, Object> safeBody = body != null ? body : Map.of();
        String question = safeBody.get("question") == null ? "" : String.valueOf(safeBody.get("question")).trim();
        int topK = safeBody.get("topK") instanceof Number n ? n.intValue() : 5;
        List<Long> kbIds = safeBody.containsKey("kbIds") ? parseLongList(safeBody.get("kbIds")) : null;
        String modelAlias = safeBody.get("modelAlias") == null ? null : String.valueOf(safeBody.get("modelAlias")).trim();

        SseEmitter emitter = new SseEmitter(60_000L);
        try {
            Map<String, Object> searchRes = kbRetrievalService.searchForMember(
                    ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), question, kbIds, topK, false);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> hits = (List<Map<String, Object>>) searchRes.getOrDefault("hits", List.of());

            // 1. 先推引用出处
            emitter.send(SseEmitter.event()
                    .name("citations")
                    .data(Map.of(
                            "retrievalMode", searchRes.getOrDefault("retrievalMode", "empty"),
                            "hits", hits)));

            // 2. 生成回答（优先调用组织对话模型，未配置或无命中时给出清晰可读答复）
            String answer;
            if (hits.isEmpty()) {
                answer = "在您当前有权限查看的企业知识库中，暂未检索到与该问题直接相关的文档内容。您可以换个关键词提问，或联系管理员确认知识库权限。";
            } else {
                String contextText = buildRagContext(hits);
                String systemPrompt = "你是企业知识库问答助手。请严格基于下方提供的企业文档参考片段回答用户问题，并在关键结论后用 [1]、[2] 标注出处编号。严禁编造文档中未提及的制度、金额或数字。";
                String userPrompt = "【参考文档片段】\n" + contextText + "\n\n【员工问题】\n" + question;
                Optional<String> llmAnswer = kbEmbeddingClient.completeChat(
                        ctx.getOrganizationId(), modelAlias, systemPrompt, userPrompt);
                answer = llmAnswer.orElseGet(() -> buildFallbackSummary(question, hits));
            }

            // 3. 分段推送 delta 并结束
            int step = 48;
            for (int i = 0; i < answer.length(); i += step) {
                String chunk = answer.substring(i, Math.min(answer.length(), i + step));
                emitter.send(SseEmitter.event().name("delta").data(Map.of("content", chunk)));
            }
            emitter.send(SseEmitter.event().name("done").data(Map.of("ok", true)));
            emitter.complete();
        } catch (IOException ex) {
            emitter.completeWithError(ex);
        }
        return emitter;
    }

    /**
     * 标准 MCP Streamable HTTP 端点（JSON-RPC 2.0）：支持 initialize / notifications/initialized / ping / tools/list / tools/call。
     */
    @PostMapping(value = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> handleMcp(@RequestBody(required = false) Map<String, Object> request) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        Map<String, Object> req = request != null ? request : Map.of();
        Object id = req.get("id");
        String method = req.get("method") == null ? "" : String.valueOf(req.get("method"));
        @SuppressWarnings("unchecked")
        Map<String, Object> params = req.get("params") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();

        return switch (method) {
            case "initialize" -> jsonRpcResult(id, Map.of(
                    "protocolVersion", "2024-11-05",
                    "capabilities", Map.of("tools", Map.of("listChanged", false)),
                    "serverInfo", Map.of("name", "haoz-work-kb", "version", "2.0.0")));
            case "notifications/initialized", "ping" -> jsonRpcResult(id, Map.of());
            case "tools/list" -> jsonRpcResult(id, Map.of("tools", buildToolDefinitions(ctx)));
            case "tools/call" -> handleToolCall(id, params, ctx);
            default -> jsonRpcError(id, -32601, "Method not found: " + method);
        };
    }

    private List<Map<String, Object>> buildToolDefinitions(DenRequestContext ctx) {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(Map.of(
                "name", "kb_list",
                "description", "列出当前员工有权限访问的企业知识库列表（按组织与部门权限自动过滤）。",
                "inputSchema", Map.of(
                        "type", "object",
                        "properties", Map.of())));
        tools.add(Map.of(
                "name", "kb_search",
                "description", "在当前员工有权限访问的企业知识库中检索制度、流程、产品手册与技术规范，返回带文件名与页码的原文片段。",
                "inputSchema", Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "query", Map.of("type", "string", "description", "要查询的自然语言问题或关键词"),
                                "kbIds", Map.of(
                                        "type", "array",
                                        "items", Map.of("type", "string"),
                                        "description", "可选，限定检索的知识库 ID 列表"),
                                "topK", Map.of("type", "integer", "description", "可选，返回条数（1~20，默认 5）")),
                        "required", List.of("query"))));
        for (KbMcpToolExtension ext : mcpToolExtensions) {
            List<Map<String, Object>> extra = ext.listTools(ctx);
            if (extra != null) {
                tools.addAll(extra);
            }
        }
        return tools;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> handleToolCall(Object id, Map<String, Object> params, DenRequestContext ctx) {
        String toolName = params.get("name") == null ? "" : String.valueOf(params.get("name")).trim();
        Map<String, Object> arguments = params.get("arguments") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();

        try {
            if ("kb_list".equals(toolName)) {
                List<Long> mcpAllowedIds = kbBaseService.resolveAuthorizedKbIds(
                        ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), null, true);
                List<Map<String, Object>> allAllowed = kbBaseService.listAuthorizedKbsForClient(
                        ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole());
                List<Map<String, Object>> filtered = allAllowed.stream()
                        .filter(item -> mcpAllowedIds.contains(Long.parseLong(String.valueOf(item.get("id")))))
                        .toList();
                return mcpTextResult(id, Map.of("total", filtered.size(), "items", filtered));
            }
            if ("kb_search".equals(toolName)) {
                String query = arguments.get("query") == null ? "" : String.valueOf(arguments.get("query")).trim();
                int topK = arguments.get("topK") instanceof Number n ? n.intValue() : 5;
                List<Long> kbIds = arguments.containsKey("kbIds") ? parseLongList(arguments.get("kbIds")) : null;
                Map<String, Object> res = kbRetrievalService.searchForMember(
                        ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), query, kbIds, topK, true);
                return mcpTextResult(id, res);
            }
            for (KbMcpToolExtension ext : mcpToolExtensions) {
                Optional<Map<String, Object>> extRes = ext.tryCallTool(toolName, arguments, ctx);
                if (extRes.isPresent()) {
                    return mcpTextResult(id, extRes.get());
                }
            }
            return jsonRpcError(id, -32601, "Unknown tool: " + toolName);
        } catch (Exception ex) {
            log.warn("内置知识工具调用失败，异常类型：{}", ex.getClass().getSimpleName());
            return jsonRpcResult(id, Map.of(
                    "isError", true,
                    "content", List.of(Map.of("type", "text", "text", "调用失败，请核对资料范围和当前权限"))));
        }
    }

    private Map<String, Object> mcpTextResult(Object id, Object payload) throws Exception {
        String jsonText = objectMapper.writeValueAsString(payload);
        return jsonRpcResult(id, Map.of(
                "isError", false,
                "content", List.of(Map.of("type", "text", "text", jsonText)),
                "structuredContent", payload));
    }

    private Map<String, Object> jsonRpcResult(Object id, Object result) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    private Map<String, Object> jsonRpcError(Object id, int code, String message) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("error", Map.of("code", code, "message", message));
        return resp;
    }

    private String buildRagContext(List<Map<String, Object>> hits) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            Map<String, Object> h = hits.get(i);
            sb.append("[").append(i + 1).append("] 来源：")
                    .append(h.getOrDefault("fileName", "未知文档"));
            if (h.get("pageNumber") != null) {
                sb.append(" · 第 ").append(h.get("pageNumber")).append(" 页");
            }
            if (h.get("sectionTitle") != null && StringUtils.hasText(String.valueOf(h.get("sectionTitle")))) {
                sb.append(" · ").append(h.get("sectionTitle"));
            }
            sb.append("\n");
            if ("qa".equals(h.get("chunkType")) && h.get("question") != null) {
                sb.append("问：").append(h.get("question")).append("\n答：");
            }
            sb.append(h.getOrDefault("content", "")).append("\n\n");
        }
        return sb.toString();
    }

    private String buildFallbackSummary(String question, List<Map<String, Object>> hits) {
        StringBuilder sb = new StringBuilder();
        sb.append("已为您从企业知识库检索到 ").append(hits.size()).append(" 条相关内容（当前组织未绑定默认问答模型，以下直接展示原文要点）：\n\n");
        for (int i = 0; i < Math.min(3, hits.size()); i++) {
            Map<String, Object> h = hits.get(i);
            sb.append(i + 1).append(". **").append(h.getOrDefault("fileName", "文档")).append("**");
            if (h.get("sectionTitle") != null) {
                sb.append("（").append(h.get("sectionTitle")).append("）");
            }
            sb.append(" [").append(i + 1).append("]\n");
            sb.append(h.getOrDefault("content", "")).append("\n\n");
        }
        return sb.toString();
    }

    /** 只有省略字段才使用旧端的默认范围，错误或空列表不能回退到所有库。 */
    private List<Long> parseLongList(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw DenApiException.badRequest("invalid_scope", "请选择有效的知识库");
        }
        List<Long> ids = new ArrayList<>();
        for (Object item : list) {
            try {
                long id = Long.parseLong(String.valueOf(item).trim());
                if (id < 1) {
                    throw DenApiException.badRequest("invalid_scope", "知识库编号无效");
                }
                ids.add(id);
            } catch (NumberFormatException ex) {
                throw DenApiException.badRequest("invalid_scope", "知识库编号无效");
            }
        }
        return ids;
    }
}
