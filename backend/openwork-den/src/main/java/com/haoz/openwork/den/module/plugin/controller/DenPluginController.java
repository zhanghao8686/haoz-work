package com.haoz.openwork.den.module.plugin.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.domain.vo.DenSimpleOkVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenMarketplaceVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginVO;
import com.haoz.openwork.den.module.plugin.service.DenPluginService;
import com.fasterxml.jackson.databind.JsonNode;
import com.haoz.openwork.den.module.plugin.service.DenPluginClientService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 企业插件、细粒度授权与内部插件市场客户端协议接口（/v1/plugins/**、/v1/marketplaces/**、/v1/resolved-plugins）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DenPluginController {

    private final DenPluginService pluginService;
    private final DenPluginClientService client;

    /**
     * 查询当前组织可见插件列表（支持 status 过滤与 includeAccess=true 返回授权明细）。
     */
    @GetMapping("/plugins")
    public Map<String, Object> listPlugins(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "includeAccess", defaultValue = "false") boolean includeAccess) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        boolean isAdmin = isOrgAdmin(ctx);
        List<DenPluginVO> items = pluginService.listPlugins(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), status, includeAccess && isAdmin, isAdmin);
        if (isAdmin && includeAccess) {
            var members = client.members(ctx.getOrganizationId());
            return Map.of("plugins", items, "items", items.stream().map(plugin -> {
                var entry = client.fields(plugin);
                entry.put("access", client.access(plugin, members));
                return entry;
            }).toList());
        }
        return Map.of("plugins", items, "items", items);
    }

    /**
     * 新建或更新企业受管插件（仅组织 owner / admin 可操作）。
     */
    @PostMapping("/plugins")
    public Map<String, Object> savePlugin(@RequestBody JsonNode body) {
        return client.create(requireOrgAdmin(), body);
    }

    /**
     * 查询当前成员可见的已解析插件清单（GET /v1/resolved-plugins）。
     */
    @GetMapping("/resolved-plugins")
    public Map<String, Object> listResolvedPlugins(
            @RequestParam(value = "pluginIds", required = false) List<String> ids) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (ids != null) return client.batch(ctx, ids);
        List<DenPluginVO> items = pluginService.listPlugins(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), "active", false, false);
        return Map.of("plugins", items);
    }

    /**
     * 解析单个插件详情（含向后兼容旧版 den_managed_resource 插件 ID）。
     */
    @GetMapping("/plugins/{pluginId}/resolved")
    public Object resolvePlugin(@PathVariable("pluginId") String pluginId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return client.resolve(ctx, pluginId);
    }

    /** 新版员工端在文件摘要缺少正文时按配置 ID 补读。 */
    @Operation(summary = "读取授权插件文件的最新版本")
    @GetMapping("/config-objects/{id}/versions/latest")
    public Map<String, Object> latest(@PathVariable("id") String id) {
        return client.latest(DenRequestContextHolder.require(), id);
    }

    /** 只有组织管理员可以修改共享技能正文。 */
    @Operation(summary = "更新插件文件的最新版本")
    @PostMapping("/config-objects/{id}/versions")
    public Map<String, Object> edit(@PathVariable("id") String id, @RequestBody JsonNode body) {
        return client.edit(requireOrgAdmin(), id, body);
    }

    /** 文件预览与插件解析共用鉴权，已撤销的成员不能通过文件路径取回正文。 */
    @Operation(summary = "读取当前成员可见的插件文件")
    @GetMapping("/plugins/{pluginId}/config-objects")
    public Map<String, Object> files(@PathVariable("pluginId") String pluginId) {
        return Map.of("items", client.resolve(DenRequestContextHolder.require(), pluginId).get("items"));
    }

    /**
     * 归档插件（仅组织管理员）。
     */
    @PostMapping("/plugins/{pluginId}/archive")
    public DenPluginVO archivePlugin(@PathVariable("pluginId") String pluginId) {
        DenRequestContext ctx = requireOrgAdmin();
        return pluginService.updatePluginStatus(ctx.getOrganizationId(), pluginId, "archived", ctx.getUserId());
    }

    /**
     * 恢复已归档插件（仅组织管理员）。
     */
    @PostMapping("/plugins/{pluginId}/restore")
    public DenPluginVO restorePlugin(@PathVariable("pluginId") String pluginId) {
        DenRequestContext ctx = requireOrgAdmin();
        return pluginService.updatePluginStatus(ctx.getOrganizationId(), pluginId, "active", ctx.getUserId());
    }

    /**
     * 更新插件的配置对象列表（仅组织管理员）。
     */
    @PostMapping("/plugins/{pluginId}/config-objects")
    public DenPluginVO updateConfigObjects(
            @PathVariable("pluginId") String pluginId,
            @RequestBody Map<String, List<Map<String, Object>>> body) {
        DenRequestContext ctx = requireOrgAdmin();
        List<Map<String, Object>> objects = body.get("configObjects");
        if (objects == null || objects.stream().anyMatch(java.util.Objects::isNull)) {
            throw DenApiException.badRequest("invalid_plugin_files", "请明确提交配置对象列表");
        }
        return pluginService.updatePluginConfigOrMcp(ctx.getOrganizationId(), pluginId, objects, null, ctx.getUserId());
    }

    /**
     * 更新插件绑定的受管 MCP 连接 ID 列表（仅组织管理员）。
     */
    @PostMapping("/plugins/{pluginId}/mcp-connections")
    public DenPluginVO updateMcpConnections(
            @PathVariable("pluginId") String pluginId,
            @RequestBody Map<String, List<String>> body) {
        DenRequestContext ctx = requireOrgAdmin();
        List<String> ids = body.get("mcpConnectionIds");
        if (ids == null || ids.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw DenApiException.badRequest("invalid_plugin_connections", "请明确提交连接编号列表");
        }
        return pluginService.updatePluginConfigOrMcp(ctx.getOrganizationId(), pluginId, null, ids, ctx.getUserId());
    }

    /**
     * 查询插件的成员/角色授权列表（仅组织管理员）。
     */
    @GetMapping("/plugins/{pluginId}/access")
    public Map<String, Object> listAccess(@PathVariable("pluginId") String pluginId) {
        DenRequestContext ctx = requireOrgAdmin();
        var plugin = pluginService.withAccess(ctx.getOrganizationId(), pluginId);
        return Map.of("grants", plugin.getAccessGrants(), "items", client.access(plugin, client.members(ctx.getOrganizationId())));
    }

    /**
     * 为插件添加成员或角色授权（仅组织管理员）。
     */
    @PostMapping("/plugins/{pluginId}/access")
    public Map<String, Object> grantAccess(
            @PathVariable("pluginId") String pluginId, @RequestBody JsonNode body) {
        return client.grant(requireOrgAdmin(), pluginId, body);
    }

    /**
     * 撤销插件的指定授权记录（仅组织管理员）。
     */
    @DeleteMapping("/plugins/{pluginId}/access/{grantId}")
    public DenSimpleOkVO revokeAccess(
            @PathVariable("pluginId") String pluginId,
            @PathVariable("grantId") String grantId) {
        DenRequestContext ctx = requireOrgAdmin();
        if (grantId.equals("org_all_" + pluginId)) {
            pluginService.setOrgWide(ctx.getOrganizationId(), pluginId, false, ctx.getUserId());
        } else {
            pluginService.revokeAccess(ctx.getOrganizationId(), pluginId, grantId, ctx.getUserId());
        }
        return DenSimpleOkVO.builder().ok(true).success(true).message("已撤销授权").build();
    }

    /**
     * 查询当前组织的内部插件市场列表（GET /v1/marketplaces）。
     */
    @GetMapping("/marketplaces")
    public Map<String, List<DenMarketplaceVO>> listMarketplaces(
            @RequestParam(value = "status", required = false) String status) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        var markets = pluginService.listMarketplaces(ctx.getOrganizationId(), status);
        return Map.of("marketplaces", markets, "items", markets);
    }

    /**
     * 解析指定内部插件市场及该市场下当前成员可见插件（GET /v1/marketplaces/{id}/resolved）。
     */
    @GetMapping("/marketplaces/{marketplaceId}/resolved")
    public DenMarketplaceVO resolveMarketplace(@PathVariable("marketplaceId") String marketplaceId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return pluginService.resolveMarketplace(ctx.getOrganizationId(), marketplaceId, ctx.getUserId(), ctx.getRole());
    }

    private boolean isOrgAdmin(DenRequestContext ctx) {
        return "owner".equals(ctx.getRole()) || "admin".equals(ctx.getRole());
    }

    private DenRequestContext requireOrgAdmin() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!isOrgAdmin(ctx)) {
            throw DenApiException.forbidden("仅组织管理员可执行插件管理操作");
        }
        return ctx;
    }
}
