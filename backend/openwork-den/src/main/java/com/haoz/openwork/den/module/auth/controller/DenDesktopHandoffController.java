package com.haoz.openwork.den.module.auth.controller;

import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.domain.form.DenHandoffCreateForm;
import com.haoz.openwork.den.module.auth.domain.form.DenHandoffExchangeForm;
import com.haoz.openwork.den.module.auth.domain.vo.DenHandoffCreateVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenHandoffExchangeVO;
import com.haoz.openwork.den.module.auth.service.DenDesktopHandoffService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 桌面端回跳换码接口与内置极简 Web 登录页（GET /login）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequiredArgsConstructor
public class DenDesktopHandoffController {

    private final DenDesktopHandoffService handoffService;

    /**
     * 生成一次性桌面回跳授权码（网页登录成功后调用，120 秒内有效、只能用一次）。
     */
    @PostMapping("/v1/auth/desktop-handoff/create")
    public DenHandoffCreateVO createGrant(@RequestBody(required = false) DenHandoffCreateForm form) {
        String clientType = form != null && form.getClientType() != null ? form.getClientType() : "desktop";
        return handoffService.createGrant(DenRequestContextHolder.require(), clientType);
    }

    /**
     * 桌面端用一次性授权码换取正式登录令牌（无需登录态，换完即作废）。
     */
    @PostMapping("/v1/auth/desktop-handoff/exchange")
    public DenHandoffExchangeVO exchangeGrant(@RequestBody DenHandoffExchangeForm form) {
        String grant = form != null ? form.getGrant() : null;
        return handoffService.exchangeGrant(grant);
    }

    /**
     * 内置极简自包含 Web 登录页，完成账号登录后自动创建桌面回跳授权码并按白名单回跳。
     */
    @GetMapping(value = {"/", "/login"}, produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> loginPage(
            @RequestParam(value = "redirect_uri", required = false) String redirectUri,
            @RequestParam(value = "webAuthReturn", required = false) String webAuthReturn) {
        String effectiveRedirect = (redirectUri != null && !redirectUri.isBlank()) ? redirectUri : webAuthReturn;
        if (!handoffService.isAllowedRedirectUri(effectiveRedirect)) {
            throw DenApiException.badRequest("invalid_redirect_uri", "不被允许的回跳地址");
        }
        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>Haoz Work 登录</title>
                  <style>
                    body { font-family: -apple-system, BlinkMacSystemFont, sans-serif; background: #f5f7fb; display: flex; justify-content: center; align-items: center; min-height: 100vh; margin: 0; }
                    .card { background: #fff; padding: 32px; border-radius: 12px; width: 360px; box-shadow: 0 8px 24px rgba(0,0,0,0.08); }
                    h2 { margin: 0 0 20px; font-size: 20px; color: #111827; }
                    label { display: block; font-size: 13px; color: #374151; margin-bottom: 6px; }
                    input { width: 100%; box-sizing: border-box; padding: 10px 12px; border: 1px solid #d1d5db; border-radius: 8px; margin-bottom: 16px; font-size: 14px; }
                    button { width: 100%; padding: 10px; background: #111827; color: #fff; border: none; border-radius: 8px; font-size: 14px; cursor: pointer; }
                    .msg { margin-top: 12px; font-size: 13px; color: #dc2626; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <h2>登录 Haoz Work</h2>
                    <form id="f">
                      <label>工作邮箱</label>
                      <input id="email" type="email" required placeholder="name@company.com" />
                      <label>密码</label>
                      <input id="password" type="password" required placeholder="请输入密码" />
                      <button type="submit">登录并授权客户端</button>
                      <div class="msg" id="msg"></div>
                    </form>
                  </div>
                  <script>
                    document.getElementById('f').addEventListener('submit', async (e) => {
                      e.preventDefault();
                      const msg = document.getElementById('msg');
                      msg.textContent = '';
                      const email = document.getElementById('email').value.trim();
                      const password = document.getElementById('password').value;
                      const loginResp = await fetch('/v1/auth/login', {
                        method: 'POST', headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({ email, password, clientType: 'web' })
                      });
                      const loginData = await loginResp.json();
                      if (!loginResp.ok) { msg.textContent = loginData.message || '登录失败'; return; }
                      const params = new URLSearchParams(window.location.search);
                      const redirectUri = params.get('redirect_uri') || params.get('webAuthReturn');
                      const desktopScheme = params.get('desktopScheme');
                      if (redirectUri || params.get('desktopAuth') === '1') {
                        const hResp = await fetch('/v1/auth/desktop-handoff/create', {
                          method: 'POST',
                          headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + loginData.token },
                          body: JSON.stringify({ clientType: redirectUri ? 'web' : 'desktop' })
                        });
                        const hData = await hResp.json();
                        if (!hResp.ok) { msg.textContent = hData.message || '签发授权码失败'; return; }
                        if (redirectUri) {
                          const sep = redirectUri.includes('?') ? '&' : '?';
                          window.location.href = redirectUri + sep + 'grant=' + encodeURIComponent(hData.grant);
                        } else {
                          const scheme = desktopScheme || 'haoz-work';
                          msg.style.color = '#059669';
                          msg.textContent = '授权成功，正在唤起客户端… 若未自动跳转请复制授权码：' + hData.grant;
                          window.location.href = scheme + '://den-auth?grant=' + encodeURIComponent(hData.grant);
                        }
                      } else {
                        msg.style.color = '#059669';
                        msg.textContent = '登录成功，可返回客户端继续操作。';
                      }
                    });
                  </script>
                </body>
                </html>
                """;
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html;charset=UTF-8")).body(html);
    }
}
