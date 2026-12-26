package com.haoz.openwork.den.module.plugin.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.domain.vo.DenSimpleOkVO;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginAccessGrantForm;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginSaveForm;
import com.haoz.openwork.den.module.plugin.domain.vo.DenMarketplaceVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginAccessVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginVO;
import com.haoz.openwork.den.module.plugin.service.DenPluginService;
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
        return Map.of("plugins", items, "items", items);
    }

    /**
     * 新建或更新企业受管插件（仅组织 owner / admin 可操作）。
     */
    @PostMapping("/plugins")
    public DenPluginVO savePlugin(@RequestBody DenPluginSaveForm form) {
        DenRequestContext ctx = requireOrgAdmin();
        return pluginService.savePlugin(ctx.getOrganizationId(), form, ctx.getUserId());
    }

    /**
     * 查询当前成员可见的已解析插件清单（GET /v1/resolved-plugins）。
     */
    @GetMapping("/resolved-plugins")
    public Map<String, Object> listResolvedPlugins() {
        DenRequestContext ctx = DenRequestContextHolder.require();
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
        return pluginService.resolvePluginById(ctx.getOrganizationId(), pluginId, ctx.getUserId(), ctx.getRole());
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
        List<Map<String, Object>> objects = body != null ? body.getOrDefault("configObjects", List.of()) : List.of();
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
        List<String> ids = body != null ? body.getOrDefault("mcpConnectionIds", List.of()) : List.of();
        return pluginService.updatePluginConfigOrMcp(ctx.getOrganizationId(), pluginId, null, ids, ctx.getUserId());
    }

    /**
     * 查询插件的成员/角色授权列表（仅组织管理员）。
     */
    @GetMapping("/plugins/{pluginId}/access")
    public Map<String, List<DenPluginAccessVO>> listAccess(@PathVariable("pluginId") String pluginId) {
        DenRequestContext ctx = requireOrgAdmin();
        return Map.of("grants", pluginService.listAccessGrants(ctx.getOrganizationId(), pluginId));
    }

    /**
     * 为插件添加成员或角色授权（仅组织管理员）。
     */
    @PostMapping("/plugins/{pluginId}/access")
    public DenPluginAccessVO grantAccess(
            @PathVariable("pluginId") String pluginId,
            @RequestBody DenPluginAccessGrantForm form) {
        DenRequestContext ctx = requireOrgAdmin();
        return pluginService.grantAccess(ctx.getOrganizationId(), pluginId, form, ctx.getUserId());
    }

    /**
     * 撤销插件的指定授权记录（仅组织管理员）。
     */
    @DeleteMapping("/plugins/{pluginId}/access/{grantId}")
    public DenSimpleOkVO revokeAccess(
            @PathVariable("pluginId") String pluginId,
            @PathVariable("grantId") String grantId) {
        DenRequestContext ctx = requireOrgAdmin();
        pluginService.revokeAccess(ctx.getOrganizationId(), pluginId, grantId, ctx.getUserId());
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
