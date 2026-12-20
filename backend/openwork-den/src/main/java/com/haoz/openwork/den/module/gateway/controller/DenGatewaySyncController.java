package com.haoz.openwork.den.module.gateway.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.gateway.domain.vo.DenLlmProvidersVO;
import com.haoz.openwork.den.module.gateway.domain.vo.DenProviderConnectVO;
import com.haoz.openwork.gateway.module.access.service.GwModelAccessService;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogFacade;
import com.haoz.openwork.gateway.module.credential.domain.entity.GwMemberProviderCredentialEntity;
import com.haoz.openwork.gateway.module.credential.domain.vo.GwMemberCredentialVO;
import com.haoz.openwork.gateway.module.credential.service.GwMemberProviderCredentialService;
import com.haoz.openwork.gateway.module.key.domain.vo.GwIssuedKeyVO;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 客户端组织模型目录同步、模型权限过滤、成员个人 OAuth 凭据绑定与受控网关密钥（ow_gw_*）签发接口。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DenGatewaySyncController {

    private final GwCatalogFacade gwCatalogFacade;
    private final com.haoz.openwork.den.api.DenOrganizationFacade organizations;
    private final com.haoz.openwork.den.api.DenSessionFacade sessions;
    private final GwApiKeyService gwApiKeyService;
    private final GwModelAccessService modelAccessService;
    private final GwMemberProviderCredentialService memberCredentialService;

    /**
     * 传统直连模型提供商列表（/v1/llm-providers）：企业网关模式统一由 /v1/inference-providers 下发，此处返回空数组避免 desktop 校验 lpr_ 前缀冲突。
     */
    @GetMapping("/llm-providers")
    public DenLlmProvidersVO listLegacyLlmProviders(
            @RequestParam(value = "scope", required = false) String scope,
            HttpServletRequest request) {
        DenLlmProvidersVO full = listUsableProviders(scope, request);
        return DenLlmProvidersVO.builder()
                .inferenceProviders(full.getInferenceProviders())
                .llmProviders(List.of())
                .providers(full.getProviders())
                .authorizationRequests(full.getAuthorizationRequests())
                .build();
    }

    /**
     * 拉取当前组织开放的 Inference 网关模型提供商与目录（按当前成员权限过滤，并严格对齐桌面端 openwork-server 契约）。
     */
    @GetMapping("/inference-providers")
    public DenLlmProvidersVO listUsableProviders(
            @RequestParam(value = "scope", required = false) String scope,
            HttpServletRequest request) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        String origin = resolveOrigin(request);
        List<DenLlmProvidersVO.DenProviderItemVO> items = new ArrayList<>();
        List<DenLlmProvidersVO.AuthorizationRequestVO> authRequests = new ArrayList<>();

        for (GwUpstreamProviderVO p : gwCatalogFacade.listOrgProviders(ctx.getOrganizationId(), true)) {
            List<GwModelCatalogVO> allowedModels = p.getModels() == null ? List.of() : p.getModels().stream()
                    .filter(m -> modelAccessService.isModelAllowedForMember(
                            ctx.getOrganizationId(), m.getId(), ctx.getUserId(), ctx.getRole()))
                    .toList();
            if ("usable".equalsIgnoreCase(scope) && allowedModels.isEmpty() && p.getModels() != null && !p.getModels().isEmpty()) {
                continue;
            }
            items.add(buildProviderItem(p, allowedModels, ctx, origin, null, authRequests));
        }
        return DenLlmProvidersVO.builder()
                .inferenceProviders(items)
                .llmProviders(List.of())
                .providers(items)
                .authorizationRequests(authRequests)
                .build();
    }

    private DenLlmProvidersVO.DenProviderItemVO buildProviderItem(
            GwUpstreamProviderVO p,
            List<GwModelCatalogVO> allowedModels,
            DenRequestContext ctx,
            String origin,
            String issuedApiKey,
            List<DenLlmProvidersVO.AuthorizationRequestVO> authRequests) {
        String authMode = p.getAuthMode() != null ? p.getAuthMode() : "org_api_key";
        String credentialStatus = "ready";
        String credentialSetId = null;
        if ("member_oauth".equalsIgnoreCase(authMode)) {
            Optional<GwMemberProviderCredentialEntity> cred = memberCredentialService.findActiveCredential(
                    ctx.getOrganizationId(), p.getId(), ctx.getUserId());
            if (cred.isPresent()) {
                credentialStatus = "ready";
                credentialSetId = cred.get().getCredentialSetId();
            } else {
                credentialStatus = "member_auth_required";
                if (authRequests != null) {
                    authRequests.add(DenLlmProvidersVO.AuthorizationRequestVO.builder()
                            .providerId(p.getId())
                            .providerName(p.getName())
                            .authorizeUrl(origin + "/v1/inference-providers/" + p.getId() + "/member-credential")
                            .reason("该模型通道要求使用员工个人 OAuth 凭据，请先完成授权绑定")
                            .build());
                }
            }
        } else if (!Boolean.TRUE.equals(p.getHasApiKey())) {
            credentialStatus = "org_credential_missing";
        }

        String provUlid = extractUlidPart(p.getId());
        String credUlid = credentialSetId != null ? extractUlidPart(credentialSetId) : provUlid;
        String effectiveCredSetId = "gcs_" + credUlid;
        String groupId = "gmg_" + provUlid;
        String gatewayBaseUrl = origin + "/api/v1/providers/" + p.getId();
        String envVarName = p.getId().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "_") + "_API_KEY";

        String npmPkg = switch (p.getProtocolFamily() != null ? p.getProtocolFamily().toLowerCase(java.util.Locale.ROOT) : "") {
            case "anthropic" -> "@ai-sdk/anthropic";
            case "gemini" -> "@ai-sdk/google";
            default -> "@ai-sdk/openai-compatible";
        };
        Map<String, Object> providerConfig = Map.of(
                "npm", npmPkg,
                "env", List.of(envVarName),
                "options", Map.of("baseURL", gatewayBaseUrl)
        );

        List<DenLlmProvidersVO.DenProviderModelVO> mappedModels = allowedModels.stream()
                .map(m -> {
                    String modelUlid = extractUlidPart(m.getId());
                    String wireModelId = "gwm_" + provUlid + "_" + credUlid + "_" + modelUlid;
                    String displayName = m.getDisplayName() != null && !m.getDisplayName().isBlank()
                            ? m.getDisplayName()
                            : m.getGatewayModelId();
                    return DenLlmProvidersVO.DenProviderModelVO.builder()
                            .id(wireModelId)
                            .name(displayName)
                            .config(Map.of("id", wireModelId, "name", displayName))
                            .upstreamModelId(m.getUpstreamModelName())
                            .modelGroupId(groupId)
                            .modelGroupName(p.getName())
                            .credentialSetId(effectiveCredSetId)
                            .credentialSetName(p.getName())
                            .gatewayModelId(m.getGatewayModelId())
                            .upstreamModelName(m.getUpstreamModelName())
                            .displayName(displayName)
                            .providerId(m.getProviderId())
                            .inputPricePerMillion(m.getInputPricePerMillion())
                            .outputPricePerMillion(m.getOutputPricePerMillion())
                            .isDefault(m.getIsDefault())
                            .enabled(m.getEnabled())
                            .build();
                })
                .toList();

        return DenLlmProvidersVO.DenProviderItemVO.builder()
                .id(p.getId())
                .providerId(p.getId())
                .name(p.getName())
                .source("openwork_gateway")
                .credentialStatus(credentialStatus)
                .authMode(authMode)
                .credentialSetId(credentialSetId)
                .protocolFamily(p.getProtocolFamily())
                .gatewayBaseUrl(gatewayBaseUrl)
                .updatedAt(java.time.Instant.now().toString())
                .providerConfig(providerConfig)
                .apiKey(issuedApiKey)
                .apiKeys(issuedApiKey != null ? Map.of(envVarName, issuedApiKey) : null)
                .models(mappedModels)
                .build();
    }

    private String extractUlidPart(String prefixedId) {
        if (prefixedId != null && prefixedId.contains("_")) {
            return prefixedId.substring(prefixedId.indexOf('_') + 1).toLowerCase(java.util.Locale.ROOT);
        }
        return prefixedId != null ? prefixedId.toLowerCase(java.util.Locale.ROOT) : "00000000000000000000000000";
    }

    /**
     * 成员为 member_oauth 模式的上游提供商绑定或更新个人 OAuth 访问令牌（加密入库）。
     */
    @PostMapping({"/llm-providers/{providerId}/member-credential", "/inference-providers/{providerId}/member-credential"})
    public GwMemberCredentialVO bindMemberCredential(
            @PathVariable("providerId") String providerId,
            @RequestBody MemberCredentialForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        gwCatalogFacade.listOrgProviders(ctx.getOrganizationId(), true).stream()
                .filter(p -> p.getId().equals(providerId))
                .findFirst()
                .orElseThrow(() -> DenApiException.notFound("模型提供商不存在或未向当前组织开放"));
        LocalDateTime expiresAt = form.getExpiresInSeconds() != null && form.getExpiresInSeconds() > 0
                ? LocalDateTime.now().plusSeconds(form.getExpiresInSeconds())
                : null;
        return organizations.dispatch(ctx.getOrganizationId(), () -> {
            sessions.lockSession(ctx);
            organizations.requireActiveMembership(ctx.getOrganizationId(), ctx.getUserId());
            return memberCredentialService.saveMemberToken(ctx.getOrganizationId(), providerId, ctx.getUserId(),
                    form.getAccessToken(), form.getRefreshToken(), expiresAt);
        });
    }

    /**
     * 成员解绑自己在指定上游提供商下的个人 OAuth 凭据。
     */
    @DeleteMapping({"/llm-providers/{providerId}/member-credential", "/inference-providers/{providerId}/member-credential"})
    public Map<String, Object> revokeMemberCredential(@PathVariable("providerId") String providerId) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        memberCredentialService.revokeMemberToken(ctx.getOrganizationId(), providerId, ctx.getUserId());
        return Map.of("revoked", true, "providerId", providerId);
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

        List<GwModelCatalogVO> allowedModels = target.getModels() == null ? List.of() : target.getModels().stream()
                .filter(m -> modelAccessService.isModelAllowedForMember(
                        ctx.getOrganizationId(), m.getId(), ctx.getUserId(), ctx.getRole()))
                .toList();

        GwIssuedKeyVO issued = organizations.dispatch(ctx.getOrganizationId(), () -> {
            sessions.lockSession(ctx);
            organizations.requireActiveMembership(ctx.getOrganizationId(), ctx.getUserId());
            return gwApiKeyService.issueKey(ctx.getOrganizationId(), ctx.getUserId(), target.getId());
        });
        String origin = resolveOrigin(request);
        String gatewayBaseUrl = origin + "/api/v1/providers/" + target.getId();
        DenLlmProvidersVO.DenProviderItemVO inferenceProvider = buildProviderItem(
                target, allowedModels, ctx, origin, issued.getApiKey(), null);

        return DenProviderConnectVO.builder()
                .id(target.getId())
                .providerId(target.getId())
                .name(target.getName())
                .protocolFamily(target.getProtocolFamily())
                .baseUrl(gatewayBaseUrl)
                .apiKey(issued.getApiKey())
                .keyPrefix(issued.getKeyPrefix())
                .models(allowedModels)
                .inferenceProvider(inferenceProvider)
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

    /**
     * 成员绑定个人 OAuth 凭据的请求参数。
     */
    @Data
    public static class MemberCredentialForm {
        /**
         * 个人 OAuth 访问令牌（服务端 AES-256-GCM 加密存储）
         */
        private String accessToken;

        /**
         * 可选刷新令牌
         */
        private String refreshToken;

        /**
         * 令牌有效秒数（可选）
         */
        private Long expiresInSeconds;
    }
}

