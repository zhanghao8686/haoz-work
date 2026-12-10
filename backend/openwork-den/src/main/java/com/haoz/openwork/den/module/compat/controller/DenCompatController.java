package com.haoz.openwork.den.module.compat.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.compat.domain.vo.DenActivationVO;
import com.haoz.openwork.den.module.compat.domain.vo.DenFeaturesVO;
import com.haoz.openwork.den.module.compat.domain.vo.DenInventoryRevisionVO;
import com.haoz.openwork.den.module.compat.domain.vo.DenMarketplacesVO;
import com.haoz.openwork.den.module.compat.domain.vo.DenMcpConnectionsVO;
import com.haoz.openwork.den.module.compat.domain.vo.DenResolvedPluginsVO;
import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 二期未启用功能（云端托管实例 / 云自动化）平滑降级与客户端启动轻接口兜底控制器（强类型 VO）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequiredArgsConstructor
public class DenCompatController {

    private final DenManagedResourceService resourceService;

    /**
     * 二期云端托管实例接口：明确返回 501 feature_disabled。
     */
    @RequestMapping({"/v1/cloud/instance", "/v1/cloud/instance/**"})
    public void cloudInstanceDisabled() {
        throw new DenApiException(501, "feature_disabled", "云端托管实例功能在当前版本未启用（二期规划）");
    }

    /**
     * 二期云自动化接口：明确返回 501 feature_disabled。
     */
    @RequestMapping({"/v1/cloud-automations", "/v1/cloud-automations/**"})
    public void cloudAutomationsDisabled() {
        throw new DenApiException(501, "feature_disabled", "云自动化功能在当前版本未启用（二期规划）");
    }

    /**
     * 客户端功能开关查询。
     */
    @GetMapping("/v1/features")
    public DenFeaturesVO getFeatures() {
        Map<String, Boolean> flags = new LinkedHashMap<>();
        flags.put("connect", true);
        flags.put("llmGateway", true);
        flags.put("desktopPolicies", true);
        flags.put("managedResources", true);
        flags.put("cloudWorkers", false);
        flags.put("cloudAutomations", false);
        flags.put("workbot", false);
        return DenFeaturesVO.builder().features(flags).build();
    }

    /**
     * 客户端激活状态查询。
     */
    @GetMapping("/v1/me/activation")
    public DenActivationVO getActivation() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return DenActivationVO.builder()
                .activated(true)
                .userId(ctx.getUserId())
                .organizationId(ctx.getOrganizationId())
                .connectEnabled(true)
                .build();
    }

    /**
     * 组织受管资产修订号查询（客户端用于增量同步判定）。
     */
    @GetMapping("/v1/org/inventory-revision")
    public DenInventoryRevisionVO getInventoryRevision() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        int count = resourceService.listEnabledByOrg(ctx.getOrganizationId(), null).size();
        return DenInventoryRevisionVO.builder()
                .organizationId(ctx.getOrganizationId())
                .revision("rev-" + count)
                .build();
    }

    /**
     * 组织已解析受管插件列表。
     */
    @GetMapping("/v1/resolved-plugins")
    public DenResolvedPluginsVO listResolvedPlugins() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        List<DenManagedResourceVO> plugins = resourceService.listEnabledByOrg(ctx.getOrganizationId(), "plugin")
                .stream()
                .map(resourceService::toSafeView)
                .toList();
        return DenResolvedPluginsVO.builder().plugins(plugins).build();
    }

    /**
     * 组织已启用 MCP 连接列表。
     */
    @GetMapping("/v1/mcp-connections")
    public DenMcpConnectionsVO listMcpConnections() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        List<DenManagedResourceVO> connections = resourceService.listEnabledByOrg(ctx.getOrganizationId(), "mcp")
                .stream()
                .map(resourceService::toSafeView)
                .toList();
        return DenMcpConnectionsVO.builder().connections(connections).build();
    }

    /**
     * 组织受管市场列表（首期返回空列表）。
     */
    @GetMapping("/v1/marketplaces")
    public DenMarketplacesVO listMarketplaces() {
        DenRequestContextHolder.require();
        return DenMarketplacesVO.builder().marketplaces(List.of()).build();
    }

    /**
     * 受管市场能力声明、个人资产库与自动化列表兜底（首期返回空列表，消除客户端控制台 404）。
     */
    @GetMapping("/v1/resources/marketplace-capabilities")
    public Map<String, Object> listMarketplaceCapabilities() {
        DenRequestContextHolder.require();
        return Map.of("capabilities", List.of(), "marketplaces", List.of());
    }

    @GetMapping("/v1/me/library")
    public Map<String, Object> getMyLibrary() {
        DenRequestContextHolder.require();
        return Map.of("plugins", List.of(), "skills", List.of(), "items", List.of());
    }

    @GetMapping("/v1/automations")
    public Map<String, Object> listAutomations() {
        DenRequestContextHolder.require();
        return Map.of("automations", List.of(), "items", List.of());
    }

    /**
     * 客户端启动诊断上报：静默接收并返回 204，不写入遥测或刷 404。
     */
    @PostMapping("/v1/diagnostics/desktop-startup")
    public ResponseEntity<Void> reportDesktopStartup() {
        return ResponseEntity.noContent().build();
    }

    /**
     * 组织功能使用埋点与遥测上报兜底：静默接收并返回 204，不写入外部遥测。
     */
    @PostMapping({"/v1/org/feature-usage", "/v1/telemetry/ingest"})
    public ResponseEntity<Void> reportFeatureUsage() {
        return ResponseEntity.noContent().build();
    }
}
