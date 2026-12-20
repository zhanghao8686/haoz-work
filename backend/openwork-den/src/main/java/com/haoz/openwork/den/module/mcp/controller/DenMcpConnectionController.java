package com.haoz.openwork.den.module.mcp.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade.ManagedWork;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpConnectionSaveForm;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpCredentialSaveForm;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpDiscoverForm;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpCheckVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionListVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpDiscoverVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpOAuthStartVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpPresetVO;
import com.haoz.openwork.den.module.mcp.service.DenMcpConnectionService;
import com.haoz.openwork.den.module.mcp.service.DenMcpCredentialService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 企业受管 MCP 连接客户端协议接口（/v1/mcp-connections/**）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@RestController
@RequestMapping("/v1/mcp-connections")
@RequiredArgsConstructor
public class DenMcpConnectionController {

    private final DenMcpConnectionService mcpConnectionService;
    private final DenMcpCredentialService mcpCredentialService;
    private final KbBaseService kbBaseService;
    private final DenOrganizationFacade organizations;

    /**
     * 查询当前组织的受管 MCP 连接列表（scope=usable 仅返回已启用项，并自动附加内置企业知识库 MCP）。
     */
    @GetMapping
    public DenMcpConnectionListVO listConnections(
            @RequestParam(value = "scope", required = false) String scope,
            HttpServletRequest request) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        boolean onlyEnabled = "usable".equalsIgnoreCase(scope);
        var mode = organizations.managedWork(ctx.getOrganizationId());
        List<DenMcpConnectionVO> items = new ArrayList<>();
        if (mode == ManagedWork.LEGACY) {
            items.addAll(mcpConnectionService.listConnections(ctx.getOrganizationId(), ctx.getUserId(), onlyEnabled));
        }
        if (mode == ManagedWork.KNOWLEDGE && !kbBaseService.resolveAuthorizedKbIds(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), null, true).isEmpty()) {
            String origin = resolveRequestOrigin(request);
            items.add(0, DenMcpConnectionVO.builder()
                    .id("mcp_builtin_kb")
                    .organizationId(ctx.getOrganizationId())
                    .name("企业知识库（内置）")
                    .slug("haoz-work-kb")
                    .transportType("streamable_http")
                    .endpointUrl(origin + "/v1/kb/mcp")
                    .authMode("none")
                    .credentialStatus("ready")
                    .hasSharedCredential(false)
                    .hasMemberCredential(false)
                    .enabled(true)
                    .updateTime(LocalDateTime.now())
                    .build());
        }
        return DenMcpConnectionListVO.builder()
                .connections(items)
                .mcpConnections(items)
                .build();
    }

    private String resolveRequestOrigin(HttpServletRequest request) {
        if (request == null) {
            return "http://localhost:1024";
        }
        String scheme = request.getHeader("X-Forwarded-Proto");
        if (scheme == null || scheme.isBlank()) {
            scheme = request.getScheme();
        }
        String host = request.getHeader("X-Forwarded-Host");
        if (host != null && !host.isBlank()) {
            return scheme + "://" + host;
        }
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }

    /**
     * 新建或更新组织受管 MCP 连接（仅组织 owner / admin 可操作）。
     */
    @PostMapping
    public DenMcpConnectionVO saveConnection(@RequestBody DenMcpConnectionSaveForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可配置受管 MCP 连接");
        }
        return mcpConnectionService.saveConnection(ctx.getOrganizationId(), form, ctx.getUserId());
    }

    /**
     * 获取常用企业 MCP 预设模板列表。
     */
    @GetMapping("/presets")
    public Map<String, List<DenMcpPresetVO>> listPresets() {
        DenRequestContextHolder.require();
        return Map.of("presets", mcpConnectionService.listPresets());
    }

    /**
     * 探测目标 MCP 服务端点的传输协议与 OAuth 元数据（带 SSRF 防护）。
     */
    @PostMapping("/discover")
    public DenMcpDiscoverVO discover(@RequestBody DenMcpDiscoverForm form) {
        DenRequestContextHolder.require();
        String url = form != null ? form.getEndpointUrl() : null;
        return mcpConnectionService.discoverEndpoint(url);
    }

    /**
     * 测试指定组织受管 MCP 连接的实时连通性。
     */
    @PostMapping("/{connectionId}/check")
    public DenMcpCheckVO check(@PathVariable("connectionId") String connectionId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return mcpConnectionService.checkConnection(ctx.getOrganizationId(), connectionId);
    }

    /**
     * 配置组织共享 MCP 凭据（仅组织 owner / admin 可操作）。
     */
    @PutMapping("/{connectionId}/shared-credential")
    public DenMcpConnectionVO saveSharedCredential(
            @PathVariable("connectionId") String connectionId,
            @RequestBody DenMcpCredentialSaveForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可配置共享 MCP 凭据");
        }
        return mcpCredentialService.saveSharedCredential(ctx.getOrganizationId(), connectionId, form, ctx.getUserId());
    }

    /**
     * 保存当前员工个人 MCP 凭据。
     */
    @PutMapping("/{connectionId}/my-credential")
    public DenMcpConnectionVO saveMyCredential(
            @PathVariable("connectionId") String connectionId,
            @RequestBody DenMcpCredentialSaveForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return mcpCredentialService.saveMemberCredential(ctx.getOrganizationId(), connectionId, ctx.getUserId(), form);
    }

    /**
     * 断开并吊销当前员工的个人 MCP 凭据。
     */
    @PostMapping("/{connectionId}/disconnect-my-account")
    public DenMcpConnectionVO disconnectMyAccount(@PathVariable("connectionId") String connectionId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return mcpCredentialService.disconnectMemberAccount(ctx.getOrganizationId(), connectionId, ctx.getUserId());
    }

    /**
     * 发起 MCP 成员 OAuth2 PKCE 授权流。
     */
    @PostMapping("/{connectionId}/connect/start")
    public DenMcpOAuthStartVO startOAuthConnect(
            @PathVariable("connectionId") String connectionId,
            HttpServletRequest request) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        String callbackUrl = resolveOrigin(request) + "/v1/mcp-connections/oauth/callback";
        return mcpCredentialService.startOAuthConnect(ctx.getOrganizationId(), connectionId, ctx.getUserId(), callbackUrl);
    }

    /**
     * OAuth2 PKCE 回调接口：换取并加密保存成员 MCP 令牌。
     */
    @GetMapping("/oauth/callback")
    public DenMcpConnectionVO oauthCallback(
            @RequestParam("state") String state,
            @RequestParam("code") String code) {
        return mcpCredentialService.completeOAuthCallback(state, code);
    }

    private String resolveOrigin(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return defaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
    }
}
