package com.haoz.openwork.den.module.mcp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.mcp.dao.DenMcpCredentialDao;
import com.haoz.openwork.den.module.mcp.domain.entity.DenMcpConnectionEntity;
import com.haoz.openwork.den.module.mcp.domain.entity.DenMcpCredentialEntity;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpCredentialSaveForm;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpOAuthStartVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 组织共享凭据、成员个人凭据与 OAuth2 PKCE 授权流服务。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenMcpCredentialService {

    private static final String OAUTH_STATE_PREFIX = "openwork:den:mcp:oauth:";
    private static final Duration OAUTH_STATE_TTL = Duration.ofMinutes(10);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final DenMcpConnectionService connectionService;
    private final DenOrganizationFacade organizations;
    private final DenMcpCredentialDao credentialDao;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /**
     * 保存组织共享 MCP 凭据（AES-256-GCM 加密存库，绝不回显明文）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenMcpConnectionVO saveSharedCredential(
            String orgId, String connectionId, DenMcpCredentialSaveForm form, String actorId) {
        DenMcpConnectionEntity conn = connectionService.requireByOrg(orgId, connectionId);
        String payloadJson = buildCredentialJson(form);
        upsertCredential(orgId, connectionId, "shared", "", payloadJson, null);
        auditLogService.record(orgId, actorId, "mcp_credential.save_shared", "mcp_connection", connectionId,
                Map.of("slug", conn.getSlug()));
        return connectionService.toSafeView(conn, actorId);
    }

    /**
     * 保存当前员工个人 MCP 凭据（AES-256-GCM 加密存库）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenMcpConnectionVO saveMemberCredential(
            String orgId, String connectionId, String userId, DenMcpCredentialSaveForm form) {
        DenMcpConnectionEntity conn = connectionService.requireByOrg(orgId, connectionId);
        String payloadJson = buildCredentialJson(form);
        upsertCredential(orgId, connectionId, "member", userId, payloadJson, null);
        return connectionService.toSafeView(conn, userId);
    }

    /**
     * 断开并吊销当前员工在该 MCP 连接上的个人凭据。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenMcpConnectionVO disconnectMemberAccount(String orgId, String connectionId, String userId) {
        DenMcpConnectionEntity conn = connectionService.requireByOrg(orgId, connectionId);
        credentialDao.update(null, new LambdaUpdateWrapper<DenMcpCredentialEntity>()
                .eq(DenMcpCredentialEntity::getConnectionId, connectionId)
                .eq(DenMcpCredentialEntity::getScopeType, "member")
                .eq(DenMcpCredentialEntity::getUserId, userId)
                .set(DenMcpCredentialEntity::getStatus, "revoked")
                .set(DenMcpCredentialEntity::getUpdateTime, LocalDateTime.now()));
        return connectionService.toSafeView(conn, userId);
    }

    /**
     * 发起 MCP 成员 OAuth2 PKCE 授权流，返回引导跳转的授权地址。
     */
    public DenMcpOAuthStartVO startOAuthConnect(String orgId, String connectionId, String userId, String callbackUrl) {
        DenMcpConnectionEntity conn = connectionService.requireByOrg(orgId, connectionId);
        Map<String, Object> oauthCfg = parseMap(conn.getOauthConfigJson());
        String authEndpoint = stringVal(oauthCfg, "authorizationUrl");
        String tokenEndpoint = stringVal(oauthCfg, "tokenUrl");
        String clientId = stringVal(oauthCfg, "clientId");
        String scope = stringVal(oauthCfg, "scope");
        if (StringUtils.isBlank(authEndpoint) || StringUtils.isBlank(tokenEndpoint) || StringUtils.isBlank(clientId)) {
            throw DenApiException.badRequest("mcp_oauth_not_configured", "该 MCP 连接未配置完整的 OAuth 端点与 Client ID");
        }

        String state = randomUrlSafe(24);
        String codeVerifier = randomUrlSafe(32);
        String codeChallenge = sha256Base64Url(codeVerifier);

        Map<String, String> statePayload = new LinkedHashMap<>();
        statePayload.put("orgId", orgId);
        statePayload.put("connectionId", connectionId);
        statePayload.put("userId", userId);
        statePayload.put("codeVerifier", codeVerifier);
        statePayload.put("redirectUri", callbackUrl);
        stringRedisTemplate.opsForValue().set(OAUTH_STATE_PREFIX + state, toJson(statePayload), OAUTH_STATE_TTL);

        StringBuilder url = new StringBuilder(authEndpoint);
        url.append(authEndpoint.contains("?") ? "&" : "?")
                .append("response_type=code")
                .append("&client_id=").append(urlEncode(clientId))
                .append("&redirect_uri=").append(urlEncode(callbackUrl))
                .append("&state=").append(urlEncode(state))
                .append("&code_challenge=").append(urlEncode(codeChallenge))
                .append("&code_challenge_method=S256");
        if (StringUtils.isNotBlank(scope)) {
            url.append("&scope=").append(urlEncode(scope));
        }

        return DenMcpOAuthStartVO.builder()
                .authUrl(url.toString())
                .state(state)
                .expiresInSeconds(OAUTH_STATE_TTL.toSeconds())
                .build();
    }

    /**
     * 处理 OAuth2 回调：校验一次性 state、用 code+PKCE 换取令牌并加密保存至成员凭据表。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenMcpConnectionVO completeOAuthCallback(String state, String code) {
        if (StringUtils.isBlank(state) || StringUtils.isBlank(code)) {
            throw DenApiException.badRequest("invalid_oauth_callback", "缺少 state 或授权码 code");
        }
        String redisKey = OAUTH_STATE_PREFIX + state.trim();
        String rawState = stringRedisTemplate.opsForValue().getAndDelete(redisKey);
        if (StringUtils.isBlank(rawState)) {
            throw DenApiException.unauthorized("OAuth 授权状态无效或已过期，请重新发起授权");
        }

        Map<String, String> stateData = parseStringMap(rawState);
        String orgId = stateData.get("orgId");
        if (organizations.managedWork(orgId) != DenOrganizationFacade.ManagedWork.LEGACY) {
            throw new DenApiException(403, "feature_disabled", "当前组织未开放外部连接");
        }
        String connectionId = stateData.get("connectionId");
        String userId = stateData.get("userId");
        String codeVerifier = stateData.get("codeVerifier");
        String redirectUri = stateData.get("redirectUri");

        DenMcpConnectionEntity conn = connectionService.requireByOrg(orgId, connectionId);
        Map<String, Object> oauthCfg = parseMap(conn.getOauthConfigJson());
        String tokenEndpoint = stringVal(oauthCfg, "tokenUrl");
        String clientId = stringVal(oauthCfg, "clientId");
        connectionService.validateEndpointUrl(tokenEndpoint);

        StringBuilder formBody = new StringBuilder();
        formBody.append("grant_type=authorization_code")
                .append("&code=").append(urlEncode(code))
                .append("&redirect_uri=").append(urlEncode(redirectUri))
                .append("&client_id=").append(urlEncode(clientId))
                .append("&code_verifier=").append(urlEncode(codeVerifier));
        if (StringUtils.isNotBlank(conn.getOauthClientSecretEnc())) {
            String clientSecret = cryptoService.decrypt(conn.getOauthClientSecretEnc());
            formBody.append("&client_secret=").append(urlEncode(clientSecret));
        }

        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(tokenEndpoint))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(formBody.toString()))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw DenApiException.badRequest("oauth_token_exchange_failed", "OAuth 令牌换取失败，HTTP " + resp.statusCode());
            }
            Map<String, Object> tokenResp = parseMap(resp.body());
            if (tokenResp == null || StringUtils.isBlank(stringVal(tokenResp, "access_token"))) {
                throw DenApiException.badRequest("oauth_token_missing", "OAuth 响应缺少 access_token");
            }
            LocalDateTime expiresAt = null;
            Object expObj = tokenResp.get("expires_in");
            if (expObj instanceof Number num && num.longValue() > 0) {
                expiresAt = LocalDateTime.now().plusSeconds(num.longValue());
            }
            upsertCredential(orgId, connectionId, "member", userId, resp.body(), expiresAt);
            return connectionService.toSafeView(conn, userId);
        } catch (DenApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw DenApiException.badRequest("oauth_token_exchange_error", "OAuth 令牌换取异常：" + ex.getMessage());
        }
    }

    private void upsertCredential(
            String orgId, String connectionId, String scopeType, String userId, String plaintextJson, LocalDateTime expiresAt) {
        String cipher = cryptoService.encrypt(plaintextJson);
        String keyVersion = "v" + cryptoService.getCurrentVersion();
        DenMcpCredentialEntity existing = credentialDao.selectOne(new LambdaQueryWrapper<DenMcpCredentialEntity>()
                .eq(DenMcpCredentialEntity::getConnectionId, connectionId)
                .eq(DenMcpCredentialEntity::getScopeType, scopeType)
                .eq(DenMcpCredentialEntity::getUserId, userId));
        if (existing == null) {
            DenMcpCredentialEntity entity = new DenMcpCredentialEntity();
            entity.setId(UlidGenerator.nextId("mcr"));
            entity.setOrganizationId(orgId);
            entity.setConnectionId(connectionId);
            entity.setScopeType(scopeType);
            entity.setUserId(userId);
            entity.setCredentialEnc(cipher);
            entity.setKeyVersion(keyVersion);
            entity.setExpiresAt(expiresAt);
            entity.setStatus("active");
            credentialDao.insert(entity);
        } else {
            existing.setCredentialEnc(cipher);
            existing.setKeyVersion(keyVersion);
            existing.setExpiresAt(expiresAt);
            existing.setStatus("active");
            existing.setUpdateTime(LocalDateTime.now());
            credentialDao.updateById(existing);
        }
    }

    private String buildCredentialJson(DenMcpCredentialSaveForm form) {
        if (form == null || (StringUtils.isBlank(form.getApiKey()) && (form.getHeaders() == null || form.getHeaders().isEmpty()))) {
            throw DenApiException.badRequest("empty_credential", "请填写 API Key 或自定义凭据头");
        }
        Map<String, Object> map = new LinkedHashMap<>();
        if (StringUtils.isNotBlank(form.getApiKey())) {
            map.put("apiKey", form.getApiKey().trim());
        }
        if (form.getHeaders() != null && !form.getHeaders().isEmpty()) {
            map.put("headers", form.getHeaders());
        }
        return toJson(map);
    }

    private String randomUrlSafe(int bytes) {
        byte[] buf = new byte[bytes];
        SECURE_RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    private String sha256Base64Url(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 计算失败", ex);
        }
    }

    private String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON 序列化失败", ex);
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private Map<String, String> parseStringMap(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private String stringVal(Map<String, Object> map, String key) {
        if (map == null || map.get(key) == null) {
            return null;
        }
        return String.valueOf(map.get(key)).trim();
    }
}
