package com.haoz.openwork.den.module.sso.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 配置企业 SSO 提供商入参。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenSsoProviderSaveForm {

    /**
     * 协议类型（oidc / saml，默认 oidc）
     */
    private String protocol;

    /**
     * 企业邮箱域名（如 acme.com）
     */
    private String emailDomain;

    /**
     * OIDC Issuer URL
     */
    private String issuerUrl;

    /**
     * Client ID
     */
    private String clientId;

    /**
     * Client Secret 明文（写入后加密存库，绝不回显）
     */
    private String clientSecret;

    /**
     * 公开扩展参数（scope、authorization_endpoint、token_endpoint、jwks_uri、id_token_signed_response_alg）
     */
    private Map<String, Object> extraConfig;

    /**
     * 是否强制该域名走 SSO
     */
    private Boolean enforced;

    /**
     * 是否启用
     */
    private Boolean enabled;
}
