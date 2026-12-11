package com.haoz.openwork.den.module.sso.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.auth.domain.vo.DenLoginVO;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationMemberDao;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import com.haoz.openwork.den.module.sso.dao.DenSsoProviderDao;
import com.haoz.openwork.den.module.sso.domain.entity.DenSsoProviderEntity;
import com.haoz.openwork.den.module.sso.domain.form.DenSsoProviderSaveForm;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoDiscoverVO;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoProviderVO;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 通用 OIDC 企业单点登录服务（支持邮箱域名路由、Authorization Code + PKCE、成员自动绑定）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenSsoService {

    private static final Set<String> VALID_PROTOCOLS = Set.of("oidc", "saml");
    private static final String OIDC_STATE_PREFIX = "openwork:den:sso:oidc:";
    private static final Duration OIDC_STATE_TTL = Duration.ofMinutes(10);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final DenSsoProviderDao ssoProviderDao;
    private final DenUserDao userDao;
    private final DenOrganizationMemberDao memberDao;
    private final DenAuthService authService;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /**
     * 查询组织的 SSO 提供商配置列表（脱敏视图）。
     */
    public List<DenSsoProviderVO> listProviders(String orgId) {
        return ssoProviderDao.selectList(new LambdaQueryWrapper<DenSsoProviderEntity>()
                        .eq(DenSsoProviderEntity::getOrganizationId, orgId)
                        .orderByDesc(DenSsoProviderEntity::getUpdateTime))
                .stream()
                .map(this::toSafeView)
                .toList();
    }

    /**
     * 新增或按企业邮箱域名更新 SSO 提供商配置（Client Secret 加密存库）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenSsoProviderVO saveProvider(String orgId, DenSsoProviderSaveForm form, String actorId) {
        if (form == null || StringUtils.isBlank(form.getEmailDomain())
                || StringUtils.isBlank(form.getIssuerUrl()) || StringUtils.isBlank(form.getClientId())) {
            throw DenApiException.badRequest("invalid_sso_config", "请填写企业邮箱域名、Issuer 地址与 Client ID");
        }
        String protocol = StringUtils.isBlank(form.getProtocol()) ? "oidc" : form.getProtocol().trim().toLowerCase(Locale.ROOT);
        if (!VALID_PROTOCOLS.contains(protocol)) {
            throw DenApiException.badRequest("invalid_protocol", "协议仅支持 oidc 或 saml");
        }
        String domain = form.getEmailDomain().trim().toLowerCase(Locale.ROOT);

        DenSsoProviderEntity existingByDomain = ssoProviderDao.selectOne(new LambdaQueryWrapper<DenSsoProviderEntity>()
                .eq(DenSsoProviderEntity::getEmailDomain, domain));
        if (existingByDomain != null && !orgId.equals(existingByDomain.getOrganizationId())) {
            throw DenApiException.conflict("email_domain_taken", "该企业邮箱域名已被其他组织绑定");
        }

        DenSsoProviderEntity entity = existingByDomain != null ? existingByDomain : new DenSsoProviderEntity();
        if (existingByDomain == null) {
            entity.setId(UlidGenerator.nextId("sso"));
            entity.setOrganizationId(orgId);
            entity.setEmailDomain(domain);
        }
        entity.setProtocol(protocol);
        entity.setIssuerUrl(form.getIssuerUrl().trim().replaceAll("/+$", ""));
        entity.setClientId(form.getClientId().trim());
        if (StringUtils.isNotBlank(form.getClientSecret())) {
            entity.setClientSecretEnc(cryptoService.encrypt(form.getClientSecret().trim()));
        }
        entity.setExtraConfigJson(toJson(form.getExtraConfig() != null ? form.getExtraConfig() : Map.of()));
        entity.setEnforcedFlag(Boolean.TRUE.equals(form.getEnforced()));
        entity.setEnabledFlag(form.getEnabled() == null ? Boolean.TRUE : form.getEnabled());
        entity.setUpdateTime(LocalDateTime.now());

        if (existingByDomain == null) {
            ssoProviderDao.insert(entity);
        } else {
            ssoProviderDao.updateById(entity);
        }
        auditLogService.record(orgId, actorId, "sso.save", "sso_provider", entity.getId(),
                Map.of("domain", domain, "protocol", protocol, "enabled", entity.getEnabledFlag()));
        return toSafeView(entity);
    }

    /**
     * 按员工邮箱域名发现是否配置了企业 SSO。
     */
    public DenSsoDiscoverVO discoverByEmail(String email) {
        if (StringUtils.isBlank(email) || !email.contains("@")) {
            return DenSsoDiscoverVO.builder().ssoEnabled(false).build();
        }
        String domain = email.trim().substring(email.indexOf('@') + 1).toLowerCase(Locale.ROOT);
        DenSsoProviderEntity provider = ssoProviderDao.selectOne(new LambdaQueryWrapper<DenSsoProviderEntity>()
                .eq(DenSsoProviderEntity::getEmailDomain, domain)
                .eq(DenSsoProviderEntity::getEnabledFlag, true));
        if (provider == null) {
            return DenSsoDiscoverVO.builder().ssoEnabled(false).build();
        }
        return DenSsoDiscoverVO.builder()
                .ssoEnabled(true)
                .providerId(provider.getId())
                .protocol(provider.getProtocol())
                .enforced(Boolean.TRUE.equals(provider.getEnforcedFlag()))
                .startUrl("/v1/auth/sso/oidc/" + provider.getId() + "/start")
                .build();
    }

    /**
     * 构造 OIDC Authorization Code + PKCE 授权跳转地址并写入 Redis 状态。
     */
    public Map<String, Object> startOidcLogin(String providerId, String callbackUrl) {
        DenSsoProviderEntity provider = requireEnabledOidc(providerId);
        Map<String, Object> discovery = resolveOidcDiscovery(provider);
        String authEndpoint = stringVal(discovery, "authorization_endpoint");
        if (StringUtils.isBlank(authEndpoint)) {
            throw DenApiException.badRequest("oidc_discovery_invalid", "无法解析 OIDC authorization_endpoint");
        }

        String state = randomUrlSafe(24);
        String codeVerifier = randomUrlSafe(32);
        String codeChallenge = sha256Base64Url(codeVerifier);

        Map<String, String> stateData = new LinkedHashMap<>();
        stateData.put("providerId", providerId);
        stateData.put("codeVerifier", codeVerifier);
        stateData.put("redirectUri", callbackUrl);
        stringRedisTemplate.opsForValue().set(OIDC_STATE_PREFIX + state, toJson(stateData), OIDC_STATE_TTL);

        Map<String, Object> extra = parseMap(provider.getExtraConfigJson());
        String scope = StringUtils.defaultIfBlank(stringVal(extra, "scope"), "openid email profile");

        String authUrl = authEndpoint + (authEndpoint.contains("?") ? "&" : "?")
                + "response_type=code"
                + "&client_id=" + urlEncode(provider.getClientId())
                + "&redirect_uri=" + urlEncode(callbackUrl)
                + "&scope=" + urlEncode(scope)
                + "&state=" + urlEncode(state)
                + "&code_challenge=" + urlEncode(codeChallenge)
                + "&code_challenge_method=S256";
        return Map.of("authUrl", authUrl, "state", state, "expiresInSeconds", OIDC_STATE_TTL.toSeconds());
    }

    /**
     * 处理 OIDC 回调：换取 id_token、校验 iss/aud/exp、自动绑定或创建组织成员并签发 ow_ses_*。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenLoginVO handleOidcCallback(String providerId, String state, String code) {
        if (StringUtils.isBlank(state) || StringUtils.isBlank(code)) {
            throw DenApiException.badRequest("invalid_oidc_callback", "缺少 state 或授权码 code");
        }
        String rawState = stringRedisTemplate.opsForValue().getAndDelete(OIDC_STATE_PREFIX + state.trim());
        if (StringUtils.isBlank(rawState)) {
            throw DenApiException.unauthorized("OIDC 登录状态无效或已过期，请重新发起登录");
        }
        Map<String, String> stateData = parseStringMap(rawState);
        if (!providerId.equals(stateData.get("providerId"))) {
            throw DenApiException.unauthorized("OIDC 提供商标识不匹配");
        }

        DenSsoProviderEntity provider = requireEnabledOidc(providerId);
        Map<String, Object> discovery = resolveOidcDiscovery(provider);
        String tokenEndpoint = stringVal(discovery, "token_endpoint");
        if (StringUtils.isBlank(tokenEndpoint)) {
            throw DenApiException.badRequest("oidc_discovery_invalid", "无法解析 OIDC token_endpoint");
        }

        StringBuilder body = new StringBuilder();
        body.append("grant_type=authorization_code")
                .append("&code=").append(urlEncode(code))
                .append("&redirect_uri=").append(urlEncode(stateData.get("redirectUri")))
                .append("&client_id=").append(urlEncode(provider.getClientId()))
                .append("&code_verifier=").append(urlEncode(stateData.get("codeVerifier")));
        if (StringUtils.isNotBlank(provider.getClientSecretEnc())) {
            body.append("&client_secret=").append(urlEncode(cryptoService.decrypt(provider.getClientSecretEnc())));
        }

        Map<String, Object> tokenResp;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(tokenEndpoint))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw DenApiException.unauthorized("OIDC 令牌换取失败，HTTP " + resp.statusCode());
            }
            tokenResp = parseMap(resp.body());
        } catch (DenApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw DenApiException.unauthorized("OIDC 令牌换取异常：" + ex.getMessage());
        }

        String idToken = stringVal(tokenResp, "id_token");
        Map<String, Object> claims = parseAndValidateIdTokenClaims(idToken, provider);
        String email = stringVal(claims, "email");
        if (StringUtils.isBlank(email) || !email.toLowerCase(Locale.ROOT).endsWith("@" + provider.getEmailDomain())) {
            throw DenApiException.forbidden("OIDC 返回邮箱不属于当前企业绑定域名：" + provider.getEmailDomain());
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        String displayName = StringUtils.defaultIfBlank(stringVal(claims, "name"), normalizedEmail.substring(0, normalizedEmail.indexOf('@')));

        // 自动关联或创建用户与组织成员记录
        DenUserEntity user = userDao.selectOne(new LambdaQueryWrapper<DenUserEntity>()
                .eq(DenUserEntity::getEmail, normalizedEmail));
        if (user == null) {
            user = new DenUserEntity();
            user.setId(UlidGenerator.nextId("usr"));
            user.setEmail(normalizedEmail);
            user.setDisplayName(displayName);
            user.setStatus("active");
            user.setActiveOrgId(provider.getOrganizationId());
            userDao.insert(user);
        }
        DenOrganizationMemberEntity member = memberDao.selectOne(new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                .eq(DenOrganizationMemberEntity::getOrganizationId, provider.getOrganizationId())
                .eq(DenOrganizationMemberEntity::getUserId, user.getId()));
        if (member == null) {
            member = new DenOrganizationMemberEntity();
            member.setId(UlidGenerator.nextId("mem"));
            member.setOrganizationId(provider.getOrganizationId());
            member.setUserId(user.getId());
            member.setRole("member");
            member.setStatus("active");
            memberDao.insert(member);
        } else if (!"active".equals(member.getStatus())) {
            throw DenApiException.forbidden("您的组织成员资格已被停用");
        }

        user.setActiveOrgId(provider.getOrganizationId());
        userDao.updateById(user);
        return authService.loginByVerifiedEmail(normalizedEmail, "web");
    }

    private DenSsoProviderEntity requireEnabledOidc(String providerId) {
        DenSsoProviderEntity provider = ssoProviderDao.selectById(providerId);
        if (provider == null || !Boolean.TRUE.equals(provider.getEnabledFlag())) {
            throw DenApiException.notFound("企业 SSO 配置不存在或未启用");
        }
        if (!"oidc".equalsIgnoreCase(provider.getProtocol())) {
            throw DenApiException.badRequest("unsupported_sso_protocol", "当前仅开放 OIDC 协议交互，SAML 仅保留配置结构");
        }
        return provider;
    }

    private Map<String, Object> resolveOidcDiscovery(DenSsoProviderEntity provider) {
        Map<String, Object> extra = parseMap(provider.getExtraConfigJson());
        if (StringUtils.isNotBlank(stringVal(extra, "authorization_endpoint"))
                && StringUtils.isNotBlank(stringVal(extra, "token_endpoint"))) {
            return extra;
        }
        try {
            URI uri = URI.create(provider.getIssuerUrl() + "/.well-known/openid-configuration");
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                return parseMap(resp.body());
            }
        } catch (Exception ignored) {
            // 回退 extraConfig
        }
        return extra;
    }

    private Map<String, Object> parseAndValidateIdTokenClaims(String idToken, DenSsoProviderEntity provider) {
        if (StringUtils.isBlank(idToken)) {
            throw DenApiException.unauthorized("OIDC 响应缺少 id_token");
        }
        String[] parts = idToken.split("\\.");
        if (parts.length < 2) {
            throw DenApiException.unauthorized("id_token 格式非法");
        }
        String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        Map<String, Object> claims = parseMap(payloadJson);

        String iss = stringVal(claims, "iss");
        if (StringUtils.isBlank(iss) || !iss.replaceAll("/+$", "").equals(provider.getIssuerUrl())) {
            throw DenApiException.unauthorized("id_token issuer 校验失败");
        }
        Object audObj = claims.get("aud");
        boolean audMatched = provider.getClientId().equals(String.valueOf(audObj))
                || (audObj instanceof List<?> list && list.contains(provider.getClientId()));
        if (!audMatched) {
            throw DenApiException.unauthorized("id_token audience 校验失败");
        }
        Object expObj = claims.get("exp");
        if (expObj instanceof Number expNum && Instant.now().getEpochSecond() > expNum.longValue()) {
            throw DenApiException.unauthorized("id_token 已过期");
        }
        return claims;
    }

    private DenSsoProviderVO toSafeView(DenSsoProviderEntity e) {
        return DenSsoProviderVO.builder()
                .id(e.getId())
                .organizationId(e.getOrganizationId())
                .protocol(e.getProtocol())
                .emailDomain(e.getEmailDomain())
                .issuerUrl(e.getIssuerUrl())
                .clientId(e.getClientId())
                .hasClientSecret(StringUtils.isNotBlank(e.getClientSecretEnc()))
                .extraConfig(parseMap(e.getExtraConfigJson()))
                .enforced(Boolean.TRUE.equals(e.getEnforcedFlag()))
                .enabled(Boolean.TRUE.equals(e.getEnabledFlag()))
                .updateTime(e.getUpdateTime())
                .build();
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
        if (StringUtils.isBlank(json)) return Map.of();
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
        if (map == null || map.get(key) == null) return null;
        return String.valueOf(map.get(key)).trim();
    }
}
