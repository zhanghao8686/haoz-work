package com.haoz.openwork.den.module.mcp.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpConnectionSaveForm;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpDiscoverForm;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpCheckVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionListVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpDiscoverVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpPresetVO;
import com.haoz.openwork.den.module.mcp.service.DenMcpConnectionService;
import lombok.RequiredArgsConstructor;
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

    /**
     * 查询当前组织的受管 MCP 连接列表（scope=usable 仅返回已启用项）。
     */
    @GetMapping
    public DenMcpConnectionListVO listConnections(
            @RequestParam(value = "scope", required = false) String scope) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        boolean onlyEnabled = "usable".equalsIgnoreCase(scope);
        List<DenMcpConnectionVO> items = mcpConnectionService.listConnections(
                ctx.getOrganizationId(), ctx.getUserId(), onlyEnabled);
        return DenMcpConnectionListVO.builder()
                .connections(items)
                .mcpConnections(items)
                .build();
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
}
