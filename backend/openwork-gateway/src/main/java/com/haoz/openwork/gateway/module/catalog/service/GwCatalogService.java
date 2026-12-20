package com.haoz.openwork.gateway.module.catalog.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.access.service.GwModelAccessService;
import com.haoz.openwork.gateway.module.catalog.dao.GwModelCatalogDao;
import com.haoz.openwork.gateway.module.catalog.dao.GwUpstreamProviderDao;
import com.haoz.openwork.gateway.module.catalog.domain.entity.GwModelCatalogEntity;
import com.haoz.openwork.gateway.module.catalog.domain.entity.GwUpstreamProviderEntity;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwConnectivityTestVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwDiscoveredModelVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.credential.service.GwMemberProviderCredentialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 上游模型商加密托管与组织模型目录（gwm_*）核心服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class GwCatalogService implements GwCatalogFacade {

    private static final Set<String> ALLOWED_PROTOCOLS = Set.of("openai", "anthropic", "gemini", "openai_compat");
    private static final Set<String> ALLOWED_AUTH_MODES = Set.of("org_api_key", "member_oauth");
    private static final TypeReference<Map<String, String>> HEADER_MAP_TYPE = new TypeReference<>() {};

    private final GwUpstreamProviderDao providerDao;
    private final GwModelCatalogDao modelCatalogDao;
    private final GwModelAccessService modelAccessService;
    private final GwMemberProviderCredentialService memberCredentialService;
    private final AesGcmCryptoService cryptoService;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public GwUpstreamProviderVO createProvider(String organizationId, GwProviderCreateForm form) {
        if (!StringUtils.hasText(organizationId)) {
            throw DenApiException.badRequest("org_required", "组织 ID 不能为空");
        }
        String authMode = form != null && StringUtils.hasText(form.getAuthMode())
                ? form.getAuthMode().trim().toLowerCase(Locale.ROOT)
                : "org_api_key";
        if (!ALLOWED_AUTH_MODES.contains(authMode)) {
            throw DenApiException.badRequest("invalid_auth_mode", "不支持的鉴权模式: " + authMode);
        }
        if (form == null || !StringUtils.hasText(form.getName()) || !StringUtils.hasText(form.getBaseUrl())
                || ("org_api_key".equals(authMode) && !StringUtils.hasText(form.getApiKey()))) {
            throw DenApiException.badRequest("invalid_provider", "提供商名称、基础地址与 API Key 不能为空");
        }
        String protocol = form.getProtocolFamily() != null ? form.getProtocolFamily().trim().toLowerCase(Locale.ROOT) : "";
        if (!ALLOWED_PROTOCOLS.contains(protocol)) {
            throw DenApiException.badRequest("invalid_protocol_family", "不支持的协议族: " + form.getProtocolFamily());
        }

        String encryptedKey = StringUtils.hasText(form.getApiKey()) ? cryptoService.encrypt(form.getApiKey().trim()) : "";
        int keyVersion = StringUtils.hasText(encryptedKey) ? extractKeyVersion(encryptedKey) : cryptoService.getCurrentVersion();

        GwUpstreamProviderEntity entity = new GwUpstreamProviderEntity();
        entity.setId(UlidGenerator.nextId("ipr_"));
        entity.setOrganizationId(organizationId);
        entity.setName(form.getName().trim());
        entity.setProtocolFamily(protocol);
        entity.setBaseUrl(trimTrailingSlash(form.getBaseUrl().trim()));
        entity.setApiKeyEnc(encryptedKey);
        entity.setKeyVersion(keyVersion);
        entity.setExtraHeadersJson(serializeHeaders(form.getExtraHeaders()));
        entity.setTimeoutMs(form.getTimeoutMs() != null && form.getTimeoutMs() > 0 ? form.getTimeoutMs() : 120000);
        entity.setEnabledFlag(form.getEnabled() == null || form.getEnabled());
        entity.setAuthMode(authMode);
        entity.setOauthConfigJson(serializeJsonObject(form.getOauthConfig()));
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        providerDao.insert(entity);

        return toProviderVO(entity, List.of());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public GwModelCatalogVO addModel(String organizationId, GwModelCatalogForm form) {
        if (!StringUtils.hasText(organizationId) || form == null
                || !StringUtils.hasText(form.getProviderId())
                || !StringUtils.hasText(form.getGatewayModelId())
                || !StringUtils.hasText(form.getUpstreamModelName())) {
            throw DenApiException.badRequest("invalid_model", "提供商 ID、网关模型别名与上游模型名不能为空");
        }
        String alias = form.getGatewayModelId().trim();
        if (!alias.startsWith("gwm_")) {
            throw DenApiException.badRequest("invalid_model_alias", "网关模型别名必须以 gwm_ 开头");
        }

        GwUpstreamProviderEntity provider = providerDao.selectById(form.getProviderId().trim());
        if (provider == null || !organizationId.equals(provider.getOrganizationId())) {
            throw DenApiException.notFound("上游提供商不存在或不属于当前组织");
        }

        Long duplicate = modelCatalogDao.selectCount(new LambdaQueryWrapper<GwModelCatalogEntity>()
                .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                .eq(GwModelCatalogEntity::getGatewayModelId, alias));
        if (duplicate != null && duplicate > 0) {
            throw DenApiException.conflict("model_alias_exists", "同组织内网关模型别名已存在: " + alias);
        }

        if (Boolean.TRUE.equals(form.getIsDefault())) {
            modelCatalogDao.update(null, new LambdaUpdateWrapper<GwModelCatalogEntity>()
                    .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                    .eq(GwModelCatalogEntity::getDefaultFlag, true)
                    .set(GwModelCatalogEntity::getDefaultFlag, false));
        }

        GwModelCatalogEntity entity = new GwModelCatalogEntity();
        entity.setId(UlidGenerator.nextId("mdl_"));
        entity.setOrganizationId(organizationId);
        entity.setProviderId(provider.getId());
        entity.setGatewayModelId(alias);
        entity.setUpstreamModelName(form.getUpstreamModelName().trim());
        entity.setDisplayName(StringUtils.hasText(form.getDisplayName()) ? form.getDisplayName().trim() : alias);
        entity.setInputPricePerMillion(form.getInputPricePerMillion() != null ? form.getInputPricePerMillion() : BigDecimal.ZERO);
        entity.setOutputPricePerMillion(form.getOutputPricePerMillion() != null ? form.getOutputPricePerMillion() : BigDecimal.ZERO);
        entity.setDefaultFlag(Boolean.TRUE.equals(form.getIsDefault()));
        entity.setEnabledFlag(form.getEnabled() == null || form.getEnabled());
        entity.setUpdateTime(LocalDateTime.now());
        modelCatalogDao.insert(entity);

        return toModelVO(entity);
    }

    @Override
    public List<GwUpstreamProviderVO> listOrgProviders(String organizationId, boolean onlyEnabled) {
        LambdaQueryWrapper<GwUpstreamProviderEntity> providerWrapper = new LambdaQueryWrapper<GwUpstreamProviderEntity>()
                .eq(GwUpstreamProviderEntity::getOrganizationId, organizationId)
                .orderByAsc(GwUpstreamProviderEntity::getCreateTime);
        if (onlyEnabled) {
            providerWrapper.eq(GwUpstreamProviderEntity::getEnabledFlag, true);
        }
        List<GwUpstreamProviderEntity> providers = providerDao.selectList(providerWrapper);
        if (providers.isEmpty()) {
            return List.of();
        }

        LambdaQueryWrapper<GwModelCatalogEntity> modelWrapper = new LambdaQueryWrapper<GwModelCatalogEntity>()
                .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                .orderByAsc(GwModelCatalogEntity::getGatewayModelId);
        if (onlyEnabled) {
            modelWrapper.eq(GwModelCatalogEntity::getEnabledFlag, true);
        }
        Map<String, List<GwModelCatalogVO>> modelsByProvider = modelCatalogDao.selectList(modelWrapper).stream()
                .map(this::toModelVO)
                .collect(Collectors.groupingBy(GwModelCatalogVO::getProviderId));

        return providers.stream()
                .map(p -> toProviderVO(p, modelsByProvider.getOrDefault(p.getId(), List.of())))
                .toList();
    }

    @Override
    public GwConnectivityTestVO testProviderConnectivity(String organizationId, String providerId) {
        GwUpstreamProviderEntity provider = providerDao.selectById(providerId);
        if (provider == null || !organizationId.equals(provider.getOrganizationId())) {
            throw DenApiException.notFound("上游提供商不存在或不属于当前组织");
        }
        String plaintextApiKey = cryptoService.decrypt(provider.getApiKeyEnc());
        String probePath = "anthropic".equals(provider.getProtocolFamily()) ? "/v1/models" : "/models";
        long start = System.currentTimeMillis();
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(6))
                    .build();
            java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(provider.getBaseUrl() + probePath))
                    .timeout(java.time.Duration.ofSeconds(8))
                    .GET();
            if ("anthropic".equals(provider.getProtocolFamily())) {
                builder.header("x-api-key", plaintextApiKey);
                builder.header("anthropic-version", "2023-06-01");
            } else {
                builder.header("Authorization", "Bearer " + plaintextApiKey);
            }
            java.net.http.HttpResponse<Void> resp = client.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.discarding());
            long latency = System.currentTimeMillis() - start;
            boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 300;
            return GwConnectivityTestVO.builder()
                    .reachable(ok)
                    .httpStatus(resp.statusCode())
                    .latencyMs(latency)
                    .message(ok ? "连通成功（HTTP " + resp.statusCode() + "）" : "上游返回异常状态码 HTTP " + resp.statusCode())
                    .build();
        } catch (Exception ex) {
            return GwConnectivityTestVO.builder()
                    .reachable(false)
                    .httpStatus(0)
                    .latencyMs(System.currentTimeMillis() - start)
                    .message("无法连接上游地址：" + ex.getClass().getSimpleName())
                    .build();
        }
    }

    @Override
    public List<GwDiscoveredModelVO> discoverUpstreamModels(String organizationId, String providerId) {
        GwUpstreamProviderEntity provider = providerDao.selectById(providerId);
        if (provider == null || !organizationId.equals(provider.getOrganizationId())) {
            throw DenApiException.notFound("上游提供商不存在或不属于当前组织");
        }
        if (!StringUtils.hasText(provider.getApiKeyEnc())) {
            throw DenApiException.badRequest("provider_key_missing", "该提供商未配置组织 API Key（如成员个人 OAuth 模式），请手动添加模型目录");
        }
        String plaintextApiKey = cryptoService.decrypt(provider.getApiKeyEnc());
        String protocol = provider.getProtocolFamily() != null ? provider.getProtocolFamily().toLowerCase(Locale.ROOT) : "openai";
        String baseUrl = trimTrailingSlash(provider.getBaseUrl());

        List<String> candidateUrls = new ArrayList<>();
        if ("anthropic".equals(protocol)) {
            candidateUrls.add(baseUrl.endsWith("/v1") ? baseUrl + "/models" : baseUrl + "/v1/models");
        } else if ("gemini".equals(protocol)) {
            candidateUrls.add(baseUrl.endsWith("/v1beta") ? baseUrl + "/models" : baseUrl + "/v1beta/models");
        } else {
            candidateUrls.add(baseUrl + "/models");
            if (!baseUrl.endsWith("/v1")) {
                candidateUrls.add(baseUrl + "/v1/models");
            }
        }

        java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(8))
                .build();

        String responseBody = null;
        int lastStatus = 0;
        for (String url : candidateUrls) {
            try {
                java.net.http.HttpRequest.Builder reqBuilder = java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create(url))
                        .timeout(java.time.Duration.ofSeconds(12))
                        .GET();
                if ("anthropic".equals(protocol)) {
                    reqBuilder.header("x-api-key", plaintextApiKey);
                    reqBuilder.header("anthropic-version", "2023-06-01");
                } else if ("gemini".equals(protocol)) {
                    reqBuilder.header("x-goog-api-key", plaintextApiKey);
                } else {
                    reqBuilder.header("Authorization", "Bearer " + plaintextApiKey);
                }
                for (Map.Entry<String, String> entry : parseHeaders(provider.getExtraHeadersJson()).entrySet()) {
                    if (StringUtils.hasText(entry.getKey()) && entry.getValue() != null) {
                        reqBuilder.header(entry.getKey(), entry.getValue());
                    }
                }
                java.net.http.HttpResponse<String> resp = client.send(
                        reqBuilder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
                lastStatus = resp.statusCode();
                if (lastStatus >= 200 && lastStatus < 300) {
                    responseBody = resp.body();
                    break;
                }
                if (lastStatus != 404) {
                    break;
                }
            } catch (Exception ex) {
                throw new DenApiException(502, "upstream_discover_failed", "连接上游拉取模型失败：" + ex.getMessage());
            }
        }
        if (responseBody == null) {
            throw new DenApiException(502, "upstream_discover_failed", "上游模型列表接口返回异常状态码 HTTP " + lastStatus);
        }

        Set<String> existingUpstreamNames = modelCatalogDao.selectList(new LambdaQueryWrapper<GwModelCatalogEntity>()
                        .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                        .eq(GwModelCatalogEntity::getProviderId, providerId))
                .stream()
                .map(GwModelCatalogEntity::getUpstreamModelName)
                .collect(Collectors.toSet());

        Map<String, GwDiscoveredModelVO> discovered = new LinkedHashMap<>();
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            if ("gemini".equals(protocol) && root.path("models").isArray()) {
                for (JsonNode item : root.path("models")) {
                    String rawName = item.path("name").asText("").trim();
                    if (!StringUtils.hasText(rawName)) {
                        continue;
                    }
                    String modelId = rawName.startsWith("models/") ? rawName.substring("models/".length()) : rawName;
                    String display = item.path("displayName").asText("").trim();
                    discovered.putIfAbsent(modelId, GwDiscoveredModelVO.builder()
                            .upstreamModelName(modelId)
                            .displayName(StringUtils.hasText(display) ? display : modelId)
                            .suggestedGatewayModelId(buildSuggestedAlias(modelId))
                            .alreadyAdded(existingUpstreamNames.contains(modelId))
                            .build());
                }
            } else if (root.path("data").isArray()) {
                for (JsonNode item : root.path("data")) {
                    String modelId = item.path("id").asText("").trim();
                    if (!StringUtils.hasText(modelId)) {
                        continue;
                    }
                    String display = item.path("display_name").asText("").trim();
                    discovered.putIfAbsent(modelId, GwDiscoveredModelVO.builder()
                            .upstreamModelName(modelId)
                            .displayName(StringUtils.hasText(display) ? display : modelId)
                            .suggestedGatewayModelId(buildSuggestedAlias(modelId))
                            .alreadyAdded(existingUpstreamNames.contains(modelId))
                            .build());
                }
            }
        } catch (Exception ex) {
            throw new DenApiException(502, "upstream_discover_parse_failed", "解析上游模型列表 JSON 失败");
        }
        return new ArrayList<>(discovered.values());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<GwModelCatalogVO> batchAddModels(String organizationId, String providerId, List<GwModelCatalogForm> models) {
        if (models == null || models.isEmpty()) {
            return List.of();
        }
        List<GwModelCatalogVO> added = new ArrayList<>();
        for (GwModelCatalogForm item : models) {
            if (item == null || !StringUtils.hasText(item.getUpstreamModelName())) {
                continue;
            }
            item.setProviderId(providerId);
            if (!StringUtils.hasText(item.getGatewayModelId())) {
                item.setGatewayModelId(buildSuggestedAlias(item.getUpstreamModelName()));
            }
            Long exists = modelCatalogDao.selectCount(new LambdaQueryWrapper<GwModelCatalogEntity>()
                    .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                    .eq(GwModelCatalogEntity::getGatewayModelId, item.getGatewayModelId().trim()));
            if (exists != null && exists > 0) {
                continue;
            }
            added.add(addModel(organizationId, item));
        }
        return added;
    }

    private String buildSuggestedAlias(String upstreamModelName) {
        String sanitized = upstreamModelName.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        if (sanitized.isEmpty()) {
            sanitized = "model";
        }
        if (sanitized.length() > 56) {
            sanitized = sanitized.substring(0, 56);
        }
        return "gwm_" + sanitized;
    }

    /**
     * 供网关推理代理内部解析上游目标与解密 API Key（绝不对外接口暴露）。
     */
    public ResolvedUpstreamTarget resolveUpstreamTarget(String organizationId, String providerId, String gatewayModelId) {
        return resolveUpstreamTarget(organizationId, providerId, gatewayModelId, null);
    }

    /**
     * 供网关推理代理内部解析上游目标、校验模型细粒度访问权限并按需解密组织或成员个人 OAuth 凭据。
     */
    public ResolvedUpstreamTarget resolveUpstreamTarget(
            String organizationId, String providerId, String gatewayModelId, String userId) {
        return resolveUpstreamTarget(organizationId, providerId, gatewayModelId, userId, null);
    }

    /** 角色只能来自内部调用方实时核验的成员记录。 */
    public ResolvedUpstreamTarget resolveUpstreamTarget(
            String organizationId, String providerId, String gatewayModelId, String userId, String role) {
        GwUpstreamProviderEntity provider = providerDao.selectById(providerId);
        if (provider == null || !organizationId.equals(provider.getOrganizationId()) || !Boolean.TRUE.equals(provider.getEnabledFlag())) {
            throw DenApiException.notFound("上游提供商不可用或不属于当前组织");
        }
        GwModelCatalogEntity model = modelCatalogDao.selectOne(new LambdaQueryWrapper<GwModelCatalogEntity>()
                .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                .eq(GwModelCatalogEntity::getProviderId, providerId)
                .eq(GwModelCatalogEntity::getGatewayModelId, gatewayModelId)
                .eq(GwModelCatalogEntity::getEnabledFlag, true));
        if (model == null && gatewayModelId != null && gatewayModelId.startsWith("gwm_")) {
            String[] parts = gatewayModelId.split("_");
            if (parts.length == 4 && parts[3].length() == 26) {
                model = modelCatalogDao.selectOne(new LambdaQueryWrapper<GwModelCatalogEntity>()
                        .eq(GwModelCatalogEntity::getOrganizationId, organizationId)
                        .eq(GwModelCatalogEntity::getProviderId, providerId)
                        .eq(GwModelCatalogEntity::getId, "mdl_" + parts[3])
                        .eq(GwModelCatalogEntity::getEnabledFlag, true));
            }
        }
        if (model == null) {
            throw DenApiException.forbidden("模型未在当前组织开放白名单中: " + gatewayModelId);
        }
        if (!modelAccessService.isModelAllowedForMember(organizationId, model.getId(), userId, role)) {
            throw DenApiException.forbidden("当前成员无权调用该模型: " + gatewayModelId);
        }
        String plaintextApiKey;
        if ("member_oauth".equalsIgnoreCase(provider.getAuthMode())) {
            plaintextApiKey = memberCredentialService.decryptAccessToken(organizationId, providerId, userId);
        } else {
            plaintextApiKey = cryptoService.decrypt(provider.getApiKeyEnc());
        }
        return new ResolvedUpstreamTarget(provider, model, plaintextApiKey, parseHeaders(provider.getExtraHeadersJson()));
    }

    /**
     * 供多上游 Fallback 路由直接解析备用提供商连接与凭据（不要求模型重复挂载到备用提供商目录）。
     */
    public ResolvedUpstreamTarget resolveFallbackProvider(
            String organizationId, String providerId, GwModelCatalogEntity primaryModel, String userId) {
        GwUpstreamProviderEntity provider = providerDao.selectById(providerId);
        if (provider == null || !organizationId.equals(provider.getOrganizationId()) || !Boolean.TRUE.equals(provider.getEnabledFlag())) {
            return null;
        }
        String plaintextApiKey;
        if ("member_oauth".equalsIgnoreCase(provider.getAuthMode())) {
            plaintextApiKey = memberCredentialService.decryptAccessToken(organizationId, providerId, userId);
        } else {
            plaintextApiKey = cryptoService.decrypt(provider.getApiKeyEnc());
        }
        return new ResolvedUpstreamTarget(provider, primaryModel, plaintextApiKey, parseHeaders(provider.getExtraHeadersJson()));
    }

    private GwUpstreamProviderVO toProviderVO(GwUpstreamProviderEntity entity, List<GwModelCatalogVO> models) {
        return GwUpstreamProviderVO.builder()
                .id(entity.getId())
                .organizationId(entity.getOrganizationId())
                .name(entity.getName())
                .protocolFamily(entity.getProtocolFamily())
                .baseUrl(entity.getBaseUrl())
                .hasApiKey(StringUtils.hasText(entity.getApiKeyEnc()))
                .keyVersion(entity.getKeyVersion())
                .timeoutMs(entity.getTimeoutMs())
                .enabled(entity.getEnabledFlag())
                .authMode(StringUtils.hasText(entity.getAuthMode()) ? entity.getAuthMode() : "org_api_key")
                .models(models)
                .build();
    }

    private GwModelCatalogVO toModelVO(GwModelCatalogEntity entity) {
        return GwModelCatalogVO.builder()
                .id(entity.getId())
                .organizationId(entity.getOrganizationId())
                .providerId(entity.getProviderId())
                .gatewayModelId(entity.getGatewayModelId())
                .upstreamModelName(entity.getUpstreamModelName())
                .displayName(entity.getDisplayName())
                .inputPricePerMillion(entity.getInputPricePerMillion())
                .outputPricePerMillion(entity.getOutputPricePerMillion())
                .isDefault(entity.getDefaultFlag())
                .enabled(entity.getEnabledFlag())
                .build();
    }

    private int extractKeyVersion(String cipherText) {
        if (cipherText != null && cipherText.startsWith("v")) {
            int idx = cipherText.indexOf(':');
            if (idx > 1) {
                try {
                    return Integer.parseInt(cipherText.substring(1, idx));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 1;
    }

    private String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String serializeHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(headers);
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_headers", "附加请求头序列化失败");
        }
    }

    private String serializeJsonObject(Map<String, Object> obj) {
        if (obj == null || obj.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_oauth_config", "OAuth 授权元数据序列化失败");
        }
    }

    private Map<String, String> parseHeaders(String raw) {
        if (!StringUtils.hasText(raw)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(raw, HEADER_MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    public record ResolvedUpstreamTarget(
            GwUpstreamProviderEntity provider,
            GwModelCatalogEntity model,
            String plaintextApiKey,
            Map<String, String> extraHeaders) {}
}
