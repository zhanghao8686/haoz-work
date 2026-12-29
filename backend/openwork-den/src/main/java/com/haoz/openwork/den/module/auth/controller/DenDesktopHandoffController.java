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
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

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
    public ResponseEntity<String> loginPage(@RequestParam MultiValueMap<String, String> params) {
        String scheme = params.getFirst("desktopScheme");
        if (List.of("redirect_uri", "webAuthReturn", "desktopScheme", "desktopAuth").stream()
                .anyMatch(key -> params.containsKey(key) && params.get(key).size() != 1)
                || (scheme != null && !handoffService.isDesktopScheme(scheme))
                || !handoffService.isAllowedRedirectUri(params.getFirst("redirect_uri"))
                || !handoffService.isAllowedRedirectUri(params.getFirst("webAuthReturn"))) {
            throw DenApiException.badRequest("invalid_redirect_uri", "不被允许的回跳地址");
        }
        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>Haoz Work 登录</title>
                  <link rel="icon" href="data:,">
                  <style>
                    body { font-family: -apple-system, BlinkMacSystemFont, sans-serif; background: #f5f7fb; display: flex; justify-content: center; align-items: center; min-height: 100vh; margin: 0; }
                    .card { background: #fff; padding: 32px; border-radius: 12px; width: min(360px, calc(100vw - 88px)); box-shadow: 0 8px 24px rgba(0,0,0,0.08); }
                    h2 { margin: 0 0 20px; font-size: 20px; color: #111827; }
                    label { display: block; font-size: 13px; color: #374151; margin-bottom: 6px; }
                    input { width: 100%; box-sizing: border-box; padding: 10px 12px; border: 1px solid #d1d5db; border-radius: 8px; margin-bottom: 16px; font-size: 14px; }
                    button { width: 100%; padding: 10px; background: #111827; color: #fff; border: none; border-radius: 8px; font-size: 14px; cursor: pointer; }
                    #sso { background: #fff; border: 1px solid #cbd5e1; color: #111827; margin-top: 12px; }
                    button:disabled { cursor: wait; opacity: .6; }
                    .msg { margin-top: 12px; font-size: 13px; color: #dc2626; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <h2>登录 Haoz Work</h2>
                    <form id="f">
                      <label for="email">工作邮箱</label>
                      <input id="email" type="email" autocomplete="username" required placeholder="name@company.com" />
                      <label for="password">密码</label>
                      <input id="password" type="password" autocomplete="current-password" required placeholder="请输入密码" />
                      <button type="submit">登录并授权客户端</button>
                      <button type="button" id="sso">企业单点登录</button>
                      <div class="msg" id="msg" role="status"></div>
                      <button type="button" id="copy" hidden>复制登录码</button>
                    </form>
                  </div>
                  <script>
                    const copy = document.getElementById('copy');
                    const msg = document.getElementById('msg');
                    const form = document.getElementById('f');
                    const emailField = document.getElementById('email');
                    const sso = document.getElementById('sso');
                    const pendingKey = 'haoz.oidc';
                    let expiry;
                    // 页面离开或登录码过期后清空复制操作。
                    function clearGrant() {
                      clearTimeout(expiry);
                      copy.hidden = true;
                      copy.onclick = null;
                    }
                    window.addEventListener('pagehide', clearGrant);
                    // 登录期间只允许一次提交。失败后恢复按钮，不自动切换登录方式。
                    async function submit(action) {
                      clearGrant();
                      msg.style.color = '';
                      msg.textContent = '正在登录…';
                      const buttons = [sso, form.querySelector('button[type=submit]')];
                      buttons.forEach(button => button.disabled = true);
                      try {
                        await action();
                      } catch {
                        msg.textContent = '登录中断，请检查网络和浏览器设置后重试。';
                      } finally {
                        buttons.forEach(button => button.disabled = false);
                      }
                    }

                    // 邮箱仅用于发现企业域，实际成员身份以身份源返回的已验证邮箱为准。
                    sso.addEventListener('click', () => {
                      if (!emailField.reportValidity()) return;
                      submit(async () => {
                        const domain = emailField.value.trim().split('@').pop();
                        const res = await fetch('/v1/auth/sso/discover?email=' + encodeURIComponent('login@' + domain));
                        const provider = await res.json();
                        if (!res.ok || !provider.ssoEnabled) {
                          msg.textContent = '该邮箱域尚未启用企业单点登录，请联系管理员。';
                          return;
                        }
                        const start = await fetch(provider.startUrl);
                        const data = await start.json();
                        if (!start.ok) { msg.textContent = data.message || '无法连接企业身份源。'; return; }
                        const path = '/v1/auth/sso/oidc/' + encodeURIComponent(provider.providerId) + '/callback';
                        sessionStorage.setItem(pendingKey, JSON.stringify({ state: data.state, path, search: location.search }));
                        location.assign(data.authUrl);
                      });
                    });

                    // 回跳参数必须与同一标签页的发起记录相符，换码前清除地址栏和临时状态。
                    async function resumeSso() {
                      const result = new URLSearchParams(location.hash.slice(1));
                      history.replaceState(null, '', location.pathname + location.search);
                      const pending = JSON.parse(sessionStorage.getItem(pendingKey) || 'null');
                      sessionStorage.removeItem(pendingKey);
                      if (!pending || pending.state !== result.get('state') || !result.get('code')
                          || pending.search !== location.search) {
                        msg.textContent = '企业登录已取消或失效，请重新登录。';
                        return;
                      }
                      const response = await fetch(pending.path + '?' + result, { headers: { Accept: 'application/json' } });
                      await finishLogin(response);
                    }
                    if (location.hash.startsWith('#state=')) submit(resumeSso);

                    form.addEventListener('submit', event => {
                      event.preventDefault();
                      submit(async () => {
                        const email = emailField.value.trim();
                        const password = document.getElementById('password').value;
                        await finishLogin(await fetch('/v1/auth/login', {
                          method: 'POST', headers: { 'Content-Type': 'application/json' },
                          body: JSON.stringify({ email, password, clientType: 'web' })
                        }));
                      });
                    });

                    // 两种登录方式共用同一套白名单和一次性客户端换码流程。
                    async function finishLogin(loginResp) {
                      const loginData = await loginResp.json();
                      if (!loginResp.ok) { msg.textContent = loginData.message || '登录失败'; return; }
                      const params = new URLSearchParams(window.location.search);
                      const redirectUri = params.get('redirect_uri') || params.get('webAuthReturn');
                      const desktopScheme = params.get('desktopScheme');
                      if (redirectUri || params.get('desktopAuth') === '1') {
                        const callback = new URL(redirectUri || (desktopScheme || 'openwork') + '://den-auth');
                        const desktop = callback.protocol !== 'http:';
                        const hResp = await fetch('/v1/auth/desktop-handoff/create', {
                          method: 'POST',
                          headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + loginData.token },
                          body: JSON.stringify({ clientType: desktop ? 'desktop' : 'web' })
                        });
                        const hData = await hResp.json();
                        if (!hResp.ok) { msg.textContent = hData.message || '签发授权码失败'; return; }
                        callback.searchParams.set('grant', hData.grant);
                        if (desktop) {
                          callback.searchParams.set('denBaseUrl', window.location.origin);
                          msg.style.color = '#059669';
                          msg.textContent = '授权成功，正在唤起客户端。未跳转时可在两分钟内复制登录码。';
                          copy.hidden = false;
                          copy.onclick = async () => {
                            try {
                              await navigator.clipboard.writeText(hData.grant);
                              msg.textContent = '已复制，请在客户端粘贴登录码。';
                              clearGrant();
                            } catch {
                              msg.textContent = '复制失败，请允许剪贴板访问后重试。';
                            }
                          };
                          expiry = setTimeout(() => {
                            clearGrant();
                            msg.textContent = '登录码已过期，请重新登录。';
                          }, 120000);
                        }
                        window.location.href = callback.href;
                      } else {
                        msg.style.color = '#059669';
                        msg.textContent = '登录成功，可返回客户端继续操作。';
                      }
                    }
                  </script>
                </body>
                </html>
                """;
        return ResponseEntity.ok().header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer")
                .header("X-Frame-Options", "DENY")
                .contentType(MediaType.parseMediaType("text/html;charset=UTF-8")).body(html);
    }
}
