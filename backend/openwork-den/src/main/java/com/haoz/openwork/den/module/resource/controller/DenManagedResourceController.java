package com.haoz.openwork.den.module.resource.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.security.McpJwtService;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 受管资源（Skills/Plugins/MCP/Prompts）与短时 MCP 令牌下发接口。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequiredArgsConstructor
public class DenManagedResourceController {

    private final DenManagedResourceService resourceService;
    private final McpJwtService mcpJwtService;

    /**
     * 拉取当前组织启用中的受管资源快照（对齐 MIT 客户端 /v1/resources 契约）。
     */
    @GetMapping("/v1/resources")
    public Map<String, Object> getResourceSnapshot() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return resourceService.getResourceSnapshot(ctx.getOrganizationId(), ctx.getUserId());
    }

    /**
     * 解析单个启用中的受管插件。
     */
    @GetMapping("/v1/plugins/{id}/resolved")
    public Map<String, Object> getResolvedPlugin(@PathVariable("id") String id) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return resourceService.getResolvedPlugin(ctx.getOrganizationId(), id);
    }

    /**
     * 拉取当前组织启用中的 Prompt 模板列表。
     */
    @GetMapping("/v1/me/prompts")
    public Map<String, Object> listMyPrompts() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return Map.of("prompts", resourceService.listEnabledPrompts(ctx.getOrganizationId()));
    }

    /**
     * 签发 15 分钟有效的短时 MCP 访问令牌（签名 HS256 JWT，绑定组织与用户）。
     */
    @PostMapping("/v1/mcp/token")
    @SuppressWarnings("unchecked")
    public Map<String, Object> mintMcpToken(@RequestBody(required = false) Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        List<String> scopes = body != null && body.get("scopes") instanceof List<?> list
                ? list.stream().map(Object::toString).toList()
                : List.of("mcp:read", "mcp:write");

        McpJwtService.MintedToken minted = mcpJwtService.mint(ctx.getUserId(), ctx.getOrganizationId(), scopes);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("token", minted.token());
        resp.put("expiresAt", minted.expiresAt().toString());
        resp.put("organizationId", ctx.getOrganizationId());
        resp.put("scopes", scopes);
        resp.put("resource", "urn:haoz-work:mcp:" + ctx.getOrganizationId());
        return resp;
    }

    /**
     * 组织管理员新增或更新受管资源。
     */
    @PostMapping("/v1/org/resources")
    @SuppressWarnings("unchecked")
    public Map<String, Object> upsertOrgResource(@RequestBody Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可管理受管资源");
        }
        String resourceType = body.get("resourceType") != null ? body.get("resourceType").toString() : null;
        String resourceKey = body.get("resourceKey") != null ? body.get("resourceKey").toString() : null;
        String name = body.get("name") != null ? body.get("name").toString() : null;
        String version = body.get("version") != null ? body.get("version").toString() : null;
        String rawSecret = body.get("secret") != null ? body.get("secret").toString() : null;
        Boolean enabled = body.get("enabled") instanceof Boolean b ? b : Boolean.TRUE;
        Map<String, Object> payload = body.get("payload") instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();

        DenManagedResourceEntity saved = resourceService.upsertResource(
                ctx.getOrganizationId(), resourceType, resourceKey, name, version, payload, rawSecret, enabled, ctx.getUserId());
        return resourceService.toSafeView(saved);
    }
}
