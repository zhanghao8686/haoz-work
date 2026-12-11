package com.haoz.openwork.den.module.sso.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 按邮箱域名发现企业 SSO 配置的返回对象（GET /v1/auth/sso/discover）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenSsoDiscoverVO {

    /**
     * 是否命中已启用的企业 SSO
     */
    private boolean ssoEnabled;

    /**
     * SSO 提供商 ID
     */
    private String providerId;

    /**
     * 协议类型（oidc / saml）
     */
    private String protocol;

    /**
     * 是否强制走 SSO 登录
     */
    private boolean enforced;

    /**
     * OIDC 登录发起入口路径
     */
    private String startUrl;
}
