package com.haoz.openwork.den.module.gateway.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.gateway.domain.vo.DenLlmProvidersVO;
import com.haoz.openwork.den.module.gateway.domain.vo.DenProviderConnectVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogFacade;
import com.haoz.openwork.gateway.module.key.domain.vo.GwIssuedKeyVO;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 客户端组织模型目录同步与受控网关密钥（ow_gw_*）签发接口。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DenGatewaySyncController {

    private final GwCatalogFacade gwCatalogFacade;
    private final GwApiKeyService gwApiKeyService;

    /**
     * 拉取当前组织开放的 LLM / Inference 模型提供商与 gwm_* 目录。
     */
    @GetMapping({"/llm-providers", "/inference-providers"})
    public DenLlmProvidersVO listUsableProviders(
            @RequestParam(value = "scope", required = false) String scope,
            HttpServletRequest request) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        String origin = resolveOrigin(request);
        List<DenLlmProvidersVO.DenProviderItemVO> items = gwCatalogFacade.listOrgProviders(ctx.getOrganizationId(), true)
                .stream()
                .map(p -> DenLlmProvidersVO.DenProviderItemVO.builder()
                        .id(p.getId())
                        .providerId(p.getId())
                        .name(p.getName())
                        .source("openwork_gateway")
                        .credentialStatus("ready")
                        .protocolFamily(p.getProtocolFamily())
                        .gatewayBaseUrl(origin + "/api/v1/providers/" + p.getId())
                        .updatedAt(java.time.Instant.now().toString())
                        .models(p.getModels())
                        .build())
                .toList();
        return DenLlmProvidersVO.builder()
                .inferenceProviders(items)
                .llmProviders(items)
                .providers(items)
                .build();
    }

    /**
     * 员工连接指定组织模型提供商，自动签发受控 ow_gw_* 网关密钥并返回网关转发地址。
     */
    @GetMapping({"/llm-providers/{providerId}/connect", "/inference-providers/{providerId}/connect"})
    public DenProviderConnectVO connectProviderGet(@PathVariable("providerId") String providerId, HttpServletRequest request) {
        return connectProviderInternal(providerId, request);
    }

    @PostMapping({"/llm-providers/{providerId}/connect", "/inference-providers/{providerId}/connect"})
    public DenProviderConnectVO connectProviderPost(@PathVariable("providerId") String providerId, HttpServletRequest request) {
        return connectProviderInternal(providerId, request);
    }

    private DenProviderConnectVO connectProviderInternal(String providerId, HttpServletRequest request) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        GwUpstreamProviderVO target = gwCatalogFacade.listOrgProviders(ctx.getOrganizationId(), true).stream()
                .filter(p -> p.getId().equals(providerId))
                .findFirst()
                .orElseThrow(() -> DenApiException.notFound("模型提供商不存在或未向当前组织开放"));

        GwIssuedKeyVO issued = gwApiKeyService.issueKey(ctx.getOrganizationId(), ctx.getUserId(), target.getId());
        String gatewayBaseUrl = resolveOrigin(request) + "/api/v1/providers/" + target.getId();

        return DenProviderConnectVO.builder()
                .id(target.getId())
                .providerId(target.getId())
                .name(target.getName())
                .protocolFamily(target.getProtocolFamily())
                .baseUrl(gatewayBaseUrl)
                .apiKey(issued.getApiKey())
                .keyPrefix(issued.getKeyPrefix())
                .models(target.getModels())
                .build();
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
