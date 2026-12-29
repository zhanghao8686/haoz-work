package com.haoz.openwork.den.module.sso.controller;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoDiscoverVO;
import com.haoz.openwork.den.module.sso.service.DenSsoService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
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
    private final Environment environment;

    /** 按工作邮箱域名发现企业单点登录入口。 */
    @Operation(summary = "发现企业登录方式")
    @GetMapping("/discover")
    public ResponseEntity<DenSsoDiscoverVO> discover(@RequestParam("email") String email) {
        return noStore().body(ssoService.discoverByEmail(email));
    }

    /** 生成授权地址，回调只使用注册的外部地址或本机开发地址。 */
    @Operation(summary = "发起企业单点登录")
    @GetMapping("/oidc/{providerId}/start")
    public ResponseEntity<Map<String, Object>> startOidc(@PathVariable String providerId, HttpServletRequest request) {
        String callbackUrl = resolveOrigin(request) + "/v1/auth/sso/oidc/" + providerId + "/callback";
        return noStore().body(ssoService.startOidcLogin(providerId, callbackUrl));
    }

    /** 浏览器先回到发起登录的标签页校验状态。原 JSON 接口负责实际换码与验签。 */
    @Operation(summary = "完成企业单点登录")
    @GetMapping("/oidc/{providerId}/callback")
    public ResponseEntity<?> oidcCallback(@PathVariable String providerId,
                                          @RequestParam(required = false) String state,
                                          @RequestParam(required = false) String code,
                                          @RequestHeader(value = "Accept", defaultValue = "") String accept) {
        if (accept.contains(MediaType.TEXT_HTML_VALUE)) {
            // 固定页面不拼接任何用户输入。原登录参数重新经过 /login 的服务端回跳白名单。
            return noStore().contentType(MediaType.parseMediaType("text/html;charset=UTF-8")).body("""
                    <!doctype html><html lang="zh-CN"><meta charset="utf-8"><title>企业登录</title>
                    <p>未能完成企业登录，请返回原客户端重新登录。</p>
                    <script>
                      const pending = JSON.parse(sessionStorage.getItem('haoz.oidc') || 'null');
                      const query = new URLSearchParams(location.search);
                      const code = query.get('code');
                      const state = query.get('state');
                      if (pending && pending.path === location.pathname && state === pending.state) {
                        const result = new URLSearchParams({ state, code: code || '' });
                        location.replace('/login' + pending.search + '#' + result);
                      }
                    </script></html>
                    """);
        }
        return noStore().body(ssoService.handleOidcCallback(providerId, state, code));
    }

    /** 登录响应不缓存，也不把带授权参数的来源页交给其他站点。 */
    private ResponseEntity.BodyBuilder noStore() {
        return ResponseEntity.ok().header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer")
                .header("X-Frame-Options", "DENY");
    }

    /** 生产反代下不从客户端的 Host 或转发头推断公开回调地址。 */
    private String resolveOrigin(HttpServletRequest request) {
        String origin = environment.getProperty("openwork.sso.public-origin", "").trim();
        if (origin.isEmpty() && environment.matchesProfiles("dev & !prod")
                && ("localhost".equals(request.getServerName()) || "127.0.0.1".equals(request.getServerName()))) {
            int port = request.getServerPort();
            return request.getScheme() + "://" + request.getServerName()
                    + (port == (request.isSecure() ? 443 : 80) ? "" : ":" + port);
        }
        try {
            URI uri = URI.create(origin);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) {
                return "https://" + uri.getRawAuthority();
            }
        } catch (IllegalArgumentException invalid) {
            throw DenApiException.badRequest("invalid_sso_origin", "企业登录公开地址格式不正确");
        }
        throw DenApiException.badRequest("invalid_sso_origin", "请配置企业登录的 HTTPS 公开地址");
    }
}
