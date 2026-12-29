package com.haoz.openwork.den.module.sso.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.sso.domain.entity.DenSsoProviderEntity;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 只从已配置的身份源读取元数据和验签公钥。令牌不能指定密钥来源或切换验签方式。
 *
 * @author haoz
 * @date 2026-12-29
 */
@Component
@RequiredArgsConstructor
public class DenOidcClient {
    private final ObjectMapper json;
    private final Environment environment;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** 授权、换码和验签地址由同一份已核对的配置确定。 */
    public record Endpoints(URI authorization, URI token, URI jwks, JWSAlgorithm algorithm) {}

    /** 保留原有手工端点模式。走自动发现时，先核对签发者，再使用返回的地址。 */
    public Endpoints discover(DenSsoProviderEntity provider, Map<String, Object> extra) {
        URI issuer = requireEndpoint(provider.getIssuerUrl());
        if (issuer.getRawQuery() != null) throw invalidConfiguration();
        JsonNode metadata = json.valueToTree(extra);
        if (!metadata.hasNonNull("authorization_endpoint") || !metadata.hasNonNull("token_endpoint")) {
            URI discovery = URI.create(StringUtils.removeEnd(issuer.toString(), "/") + "/.well-known/openid-configuration");
            metadata = readJson(HttpRequest.newBuilder(discovery).GET());
            if (!issuer.toString().equals(metadata.path("issuer").textValue())) throw invalidConfiguration();
        }
        JWSAlgorithm algorithm = switch (String.valueOf(extra.getOrDefault("id_token_signed_response_alg", "RS256"))) {
            case "RS256" -> JWSAlgorithm.RS256;
            case "HS256" -> JWSAlgorithm.HS256;
            default -> throw invalidConfiguration();
        };
        URI keys = JWSAlgorithm.RS256.equals(algorithm) ? requireEndpoint(metadata.path("jwks_uri").textValue()) : null;
        return new Endpoints(requireEndpoint(metadata.path("authorization_endpoint").textValue()),
                requireEndpoint(metadata.path("token_endpoint").textValue()), keys, algorithm);
    }

    /** 生产必须使用 HTTPS。仅开发配置允许回环身份源，便于隔离测试。 */
    public URI requireEndpoint(String value) {
        try {
            URI uri = URI.create(StringUtils.defaultString(value));
            boolean local = environment.matchesProfiles("dev & !prod") && "http".equalsIgnoreCase(uri.getScheme())
                    && ("127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost()));
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                    || (!local && !"https".equalsIgnoreCase(uri.getScheme()))) throw invalidConfiguration();
            return uri;
        } catch (IllegalArgumentException malformed) {
            throw invalidConfiguration();
        }
    }

    /** 用授权码换取身份，仅在签名、时间、身份源、客户端和单次请求都匹配后才返回声明。 */
    public JWTClaimsSet exchange(Endpoints endpoints, String form, String secret, DenSsoProviderEntity provider,
                                 String nonce) {
        var response = readJson(HttpRequest.newBuilder(endpoints.token())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
        try {
            SignedJWT token = SignedJWT.parse(response.path("id_token").asText(""));
            if (!endpoints.algorithm().equals(token.getHeader().getAlgorithm())
                    || !verify(token, endpoints, secret)) throw invalidIdentity();
            JWTClaimsSet claims = token.getJWTClaimsSet();
            Instant now = Instant.now();
            String authorizedParty = claims.getStringClaim("azp");
            if (!provider.getIssuerUrl().equals(claims.getIssuer())
                    || !List.of(provider.getClientId()).equals(claims.getAudience())
                    || (authorizedParty != null && !provider.getClientId().equals(authorizedParty))
                    || StringUtils.isBlank(claims.getSubject()) || StringUtils.isBlank(nonce)
                    || !nonce.equals(claims.getStringClaim("nonce"))
                    || claims.getExpirationTime() == null || !now.isBefore(claims.getExpirationTime().toInstant())
                    || claims.getIssueTime() == null || claims.getIssueTime().toInstant().isAfter(now.plusSeconds(60))
                    || (claims.getNotBeforeTime() != null && claims.getNotBeforeTime().toInstant().isAfter(now))
                    || !Boolean.TRUE.equals(claims.getClaim("email_verified"))
                    || StringUtils.isBlank(claims.getStringClaim("email"))) {
                throw invalidIdentity();
            }
            return claims;
        } catch (ParseException | JOSEException | IllegalArgumentException invalid) {
            throw invalidIdentity();
        }
    }

    /** 按注册算法核验。每轮重新读取公钥以支持轮换，拒绝含糊的选钥结果。 */
    private boolean verify(SignedJWT token, Endpoints endpoints, String secret) throws ParseException, JOSEException {
        if (JWSAlgorithm.HS256.equals(endpoints.algorithm())) {
            return StringUtils.isNotBlank(secret) && token.verify(new MACVerifier(secret.getBytes(StandardCharsets.UTF_8)));
        }
        JsonNode keys = readJson(HttpRequest.newBuilder(endpoints.jwks()).GET());
        var matches = new JWKSelector(JWKMatcher.forJWSHeader(token.getHeader())).select(JWKSet.parse(keys.toString()));
        return matches.size() == 1 && matches.get(0) instanceof RSAKey key && !key.isPrivate()
                && key.size() >= 2048 && token.verify(new RSASSAVerifier(key.toRSAPublicKey()));
    }

    /** 不跟随重定向，不把上游的响应、地址或异常详情带回登录页。 */
    private JsonNode readJson(HttpRequest.Builder request) {
        try {
            var response = http.send(request.timeout(Duration.ofSeconds(10)).header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200 || response.body().length > 1024 * 1024) throw invalidIdentity();
            JsonNode body = json.readTree(response.body());
            if (body == null || !body.isObject() || body.has("error")) throw invalidIdentity();
            return body;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw invalidIdentity();
        } catch (IOException unavailable) {
            throw invalidIdentity();
        }
    }

    /** 身份源不可用时请管理员核实配置。 */
    private DenApiException invalidConfiguration() {
        return DenApiException.badRequest("oidc_discovery_invalid", "请核对企业身份源地址、签发者和签名配置");
    }

    /** 登录失败信息不携带令牌、身份声明或上游诊断内容。 */
    private DenApiException invalidIdentity() {
        return DenApiException.unauthorized("企业身份核验失败，请重新登录或联系管理员");
    }
}
