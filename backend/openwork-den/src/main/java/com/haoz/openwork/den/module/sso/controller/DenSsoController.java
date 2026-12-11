package com.haoz.openwork.den.module.sso.controller;

import com.haoz.openwork.den.module.auth.domain.vo.DenLoginVO;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoDiscoverVO;
import com.haoz.openwork.den.module.sso.service.DenSsoService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 企业 OIDC 单点登录公开路由与回调接口（/v1/auth/sso/**）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@RestController
@RequestMapping("/v1/auth/sso")
@RequiredArgsConstructor
public class DenSsoController {

    private final DenSsoService ssoService;

    /**
     * 按输入的工作邮箱域名发现是否启用了企业 SSO。
     */
    @GetMapping("/discover")
    public DenSsoDiscoverVO discover(@RequestParam("email") String email) {
        return ssoService.discoverByEmail(email);
    }

    /**
     * 发起指定企业提供商的 OIDC Authorization Code + PKCE 登录，返回跳转地址。
     */
    @GetMapping("/oidc/{providerId}/start")
    public Map<String, Object> startOidc(
            @PathVariable("providerId") String providerId,
            HttpServletRequest request) {
        String callbackUrl = resolveOrigin(request) + "/v1/auth/sso/oidc/" + providerId + "/callback";
        return ssoService.startOidcLogin(providerId, callbackUrl);
    }

    /**
     * 处理 OIDC IdP 回调：验签 id_token、自动关联或创建成员并签发 ow_ses_* 会话令牌。
     */
    @GetMapping("/oidc/{providerId}/callback")
    public DenLoginVO oidcCallback(
            @PathVariable("providerId") String providerId,
            @RequestParam("state") String state,
            @RequestParam("code") String code) {
        return ssoService.handleOidcCallback(providerId, state, code);
    }

    private String resolveOrigin(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return defaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
    }
}
