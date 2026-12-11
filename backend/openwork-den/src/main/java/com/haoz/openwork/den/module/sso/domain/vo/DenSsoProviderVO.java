package com.haoz.openwork.den.module.sso.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 企业 SSO 提供商脱敏展示对象（零明文 Secret）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenSsoProviderVO {

    /**
     * SSO 配置 ID（sso_ 前缀）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 协议类型（oidc / saml）
     */
    private String protocol;

    /**
     * 绑定的企业邮箱域名
     */
    private String emailDomain;

    /**
     * OIDC Issuer 地址
     */
    private String issuerUrl;

    /**
     * Client ID
     */
    private String clientId;

    /**
     * 是否已配置加密 Client Secret
     */
    private boolean hasClientSecret;

    /**
     * 扩展配置 JSON
     */
    private Map<String, Object> extraConfig;

    /**
     * 是否强制 SSO 登录
     */
    private boolean enforced;

    /**
     * 是否启用
     */
    private boolean enabled;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
