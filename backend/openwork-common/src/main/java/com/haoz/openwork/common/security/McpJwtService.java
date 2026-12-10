package com.haoz.openwork.common.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 短时 MCP 访问令牌（HS256 JWT，默认 15 分钟有效）签发与验签服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
public class McpJwtService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final long DEFAULT_TTL_SECONDS = 900L;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final byte[] signingKey;
    private final ObjectMapper objectMapper;

    @Autowired
    public McpJwtService(Environment env, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        String rawSecret = env.getProperty("OPENWORK_MCP_JWT_SECRET");
        if (!StringUtils.hasText(rawSecret)) {
            rawSecret = env.getProperty("OPENWORK_CRYPTO_MASTER_KEY_V1");
        }
        if (!StringUtils.hasText(rawSecret)) {
            rawSecret = env.getProperty("OPENWORK_DB_PASSWORD");
        }
        if (!StringUtils.hasText(rawSecret)) {
            throw new IllegalStateException("必须配置 OPENWORK_MCP_JWT_SECRET 或 OPENWORK_CRYPTO_MASTER_KEY_V1 环境变量");
        }
        this.signingKey = sha256("haoz-work-mcp-jwt:" + rawSecret);
    }

    /**
     * 签发绑定用户、组织与权限范围的短时 MCP JWT 令牌。
     */
    public MintedToken mint(String userId, String organizationId, List<String> scopes) {
        return mint(userId, organizationId, scopes, DEFAULT_TTL_SECONDS);
    }

    public MintedToken mint(String userId, String organizationId, List<String> scopes, long ttlSeconds) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);

        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", userId);
        claims.put("org", organizationId);
        claims.put("scopes", scopes != null ? scopes : List.of("mcp:read"));
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", expiresAt.getEpochSecond());

        try {
            String h = base64Url(objectMapper.writeValueAsBytes(header));
            String p = base64Url(objectMapper.writeValueAsBytes(claims));
            String sig = sign(h + "." + p);
            return new MintedToken(h + "." + p + "." + sig, expiresAt);
        } catch (Exception ex) {
            throw new IllegalStateException("签发 MCP JWT 失败", ex);
        }
    }

    /**
     * 校验 MCP JWT 签名与过期时间，通过后返回载荷声明。
     */
    public Map<String, Object> verify(String token) {
        if (!StringUtils.hasText(token)) {
            throw DenApiException.unauthorized("缺少 MCP 令牌");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw DenApiException.unauthorized("MCP 令牌格式非法");
        }
        String expectedSig = sign(parts[0] + "." + parts[1]);
        if (!MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                parts[2].getBytes(StandardCharsets.UTF_8))) {
            throw DenApiException.unauthorized("MCP 令牌签名无效");
        }
        try {
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, MAP_TYPE);
            Object expObj = claims.get("exp");
            long exp = expObj instanceof Number n ? n.longValue() : 0L;
            if (exp <= Instant.now().getEpochSecond()) {
                throw DenApiException.unauthorized("MCP 令牌已过期");
            }
            return claims;
        } catch (DenApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw DenApiException.unauthorized("MCP 令牌解析失败");
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(signingKey, HMAC_ALG));
            return base64Url(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 签名异常", ex);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record MintedToken(String token, Instant expiresAt) {}
}
