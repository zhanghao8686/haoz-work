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
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.sso.dao.DenSsoProviderDao;
import com.haoz.openwork.den.module.sso.domain.entity.DenSsoProviderEntity;
import com.haoz.openwork.den.module.sso.domain.form.DenSsoProviderSaveForm;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoDiscoverVO;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoProviderVO;
import com.haoz.openwork.den.module.sso.manager.DenOidcClient;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
    private static final Set<String> PUBLIC_OPTIONS = Set.of("scope", "authorization_endpoint",
            "token_endpoint", "jwks_uri", "id_token_signed_response_alg");
    private static final String OIDC_STATE_PREFIX = "openwork:den:sso:oidc:";
    private static final Duration OIDC_STATE_TTL = Duration.ofMinutes(10);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final DenSsoProviderDao ssoProviderDao;
    private final DenOrganizationService organizations;
    private final DenSsoPolicy policy;
    private final DenOidcClient oidc;
    private final TransactionTemplate transactions;
    private final DenAuthService authService;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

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

        if ("oidc".equals(protocol) && !Boolean.FALSE.equals(form.getEnabled())) {
            oidc.requireEndpoint(form.getIssuerUrl().trim());
        }
        organizations.lockPolicy(orgId, true);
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
        Map<String, Object> previous = parseMap(entity.getExtraConfigJson());
        Map<String, Object> extra = form.getExtraConfig() != null ? form.getExtraConfig() : previous;
        if (form.getExtraConfig() != null && (!PUBLIC_OPTIONS.containsAll(extra.keySet())
                || extra.values().stream().anyMatch(value -> !(value instanceof String)))) {
            throw DenApiException.badRequest("invalid_sso_options", "扩展配置只能填写公开的 OIDC 端点、范围和签名算法");
        }
        // 不允许把原身份源的凭据顺带发给修改后的客户端或换码地址。
        if (existingByDomain != null && StringUtils.isNotBlank(entity.getClientSecretEnc())
                && StringUtils.isBlank(form.getClientSecret())
                && (!entity.getIssuerUrl().equals(form.getIssuerUrl().trim())
                    || !entity.getClientId().equals(form.getClientId().trim())
                    || !Objects.equals(extra.get("token_endpoint"), previous.get("token_endpoint")))) {
            throw DenApiException.badRequest("sso_secret_required", "修改身份源或客户端时请重新填写 Client Secret");
        }
        entity.setProtocol(protocol);
        entity.setIssuerUrl(form.getIssuerUrl().trim());
        entity.setClientId(form.getClientId().trim());
        if (StringUtils.isNotBlank(form.getClientSecret())) {
            entity.setClientSecretEnc(cryptoService.encrypt(form.getClientSecret().trim()));
        }
        entity.setExtraConfigJson(toJson(extra));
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
        DenSsoProviderEntity provider = policy.findEnabled(email);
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
        Map<String, Object> extra = parseMap(provider.getExtraConfigJson());
        var endpoints = oidc.discover(provider, extra);
        String authEndpoint = endpoints.authorization().toString();
        String nonce = randomUrlSafe(24);
        String state = randomUrlSafe(24);
        String codeVerifier = randomUrlSafe(32);
        String codeChallenge = sha256Base64Url(codeVerifier);

        Map<String, String> stateData = new LinkedHashMap<>();
        stateData.put("providerId", providerId);
        stateData.put("revision", provider.getUpdateTime().toString());
        stateData.put("nonce", nonce);
        stateData.put("codeVerifier", codeVerifier);
        stateData.put("redirectUri", callbackUrl);
        stringRedisTemplate.opsForValue().set(OIDC_STATE_PREFIX + state, toJson(stateData), OIDC_STATE_TTL);

        String scope = StringUtils.defaultIfBlank(stringVal(extra, "scope"), "openid email profile");

        String authUrl = authEndpoint + (authEndpoint.contains("?") ? "&" : "?")
                + "response_type=code"
                + "&client_id=" + urlEncode(provider.getClientId())
                + "&redirect_uri=" + urlEncode(callbackUrl)
                + "&scope=" + urlEncode(scope)
                + "&state=" + urlEncode(state)
                + "&nonce=" + urlEncode(nonce)
                + "&code_challenge=" + urlEncode(codeChallenge)
                + "&code_challenge_method=S256";
        return Map.of("authUrl", authUrl, "state", state, "expiresInSeconds", OIDC_STATE_TTL.toSeconds());
    }

    /** 消费单次登录状态，在数据库事务外完成换码与验签，避免等待身份源时占用连接。 */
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
        requireSameRevision(provider, stateData);
        var endpoints = oidc.discover(provider, parseMap(provider.getExtraConfigJson()));
        StringBuilder body = new StringBuilder();
        body.append("grant_type=authorization_code")
                .append("&code=").append(urlEncode(code))
                .append("&redirect_uri=").append(urlEncode(stateData.get("redirectUri")))
                .append("&client_id=").append(urlEncode(provider.getClientId()))
                .append("&code_verifier=").append(urlEncode(stateData.get("codeVerifier")));
        String secret = StringUtils.isBlank(provider.getClientSecretEnc())
                ? null : cryptoService.decrypt(provider.getClientSecretEnc());
        if (secret != null) body.append("&client_secret=").append(urlEncode(secret));
        var claims = oidc.exchange(endpoints, body.toString(), secret, provider, stateData.get("nonce"));
        String email = stringVal(claims.getClaims(), "email").toLowerCase(Locale.ROOT);
        if (email.length() > 255 || email.indexOf('@') <= 0 || email.indexOf('@') != email.lastIndexOf('@')
                || !email.endsWith("@" + provider.getEmailDomain())) {
            throw DenApiException.forbidden("企业邮箱与当前组织不匹配");
        }
        String name = StringUtils.left(stringVal(claims.getClaims(), "name"), 128);
        return transactions.execute(status -> {
            // 换码期间管理员可能已停用或更换身份源，签发前与保存配置共用组织锁。
            organizations.lockPolicy(provider.getOrganizationId(), true);
            requireSameRevision(requireEnabledOidc(providerId), stateData);
            organizations.activateSsoMember(provider.getOrganizationId(), email, name);
            return authService.loginByVerifiedEmail(email, "web");
        });
    }

    /** 配置变更使在途状态失效，旧版本未绑定 nonce 的请求也需要重新发起。 */
    private void requireSameRevision(DenSsoProviderEntity provider, Map<String, String> state) {
        if (!provider.getUpdateTime().toString().equals(state.get("revision")) || StringUtils.isBlank(state.get("nonce"))) {
            throw DenApiException.unauthorized("企业登录配置已更新，请重新登录");
        }
    }

    /** 未配置、已停用或仅预留的协议不得发起登录。 */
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

    /** 对外只返回密钥是否已设置。 */
    private DenSsoProviderVO toSafeView(DenSsoProviderEntity e) {
        return DenSsoProviderVO.builder()
                .id(e.getId())
                .organizationId(e.getOrganizationId())
                .protocol(e.getProtocol())
                .emailDomain(e.getEmailDomain())
                .issuerUrl(e.getIssuerUrl())
                .clientId(e.getClientId())
                .hasClientSecret(StringUtils.isNotBlank(e.getClientSecretEnc()))
                .extraConfig(publicOptions(e.getExtraConfigJson()))
                .enforced(Boolean.TRUE.equals(e.getEnforcedFlag()))
                .enabled(Boolean.TRUE.equals(e.getEnabledFlag()))
                .updateTime(e.getUpdateTime())
                .build();
    }

    /** 历史配置也按公开字段返回，不把未知字段或嵌套对象带到浏览器。 */
    private Map<String, Object> publicOptions(String config) {
        Map<String, Object> options = new LinkedHashMap<>(parseMap(config));
        options.entrySet().removeIf(entry -> !PUBLIC_OPTIONS.contains(entry.getKey()) || !(entry.getValue() instanceof String));
        return options;
    }

    /** 生成单次使用的 URL 安全随机值。 */
    private String randomUrlSafe(int bytes) {
        byte[] buf = new byte[bytes];
        SECURE_RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /** 按 PKCE 的 S256 规则生成挑战值。 */
    private String sha256Base64Url(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 计算失败", ex);
        }
    }

    /** 按表单规则编码 OIDC 参数。 */
    private String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }

    /** 序列化配置或单次登录状态。 */
    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON 序列化失败", ex);
        }
    }

    /** 读取可选的身份源配置。 */
    private Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_sso_options", "企业身份源配置格式不正确");
        }
    }

    /** 状态损坏时按缺失处理，后续检查会拒绝登录。 */
    private Map<String, String> parseStringMap(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    /** 规范化可选文本字段。 */
    private String stringVal(Map<String, Object> map, String key) {
        if (map == null || map.get(key) == null) return null;
        return String.valueOf(map.get(key)).trim();
    }
}
