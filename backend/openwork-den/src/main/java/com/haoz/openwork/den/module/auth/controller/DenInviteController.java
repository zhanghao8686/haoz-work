package com.haoz.openwork.den.module.auth.controller;

import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.domain.form.DenAcceptInviteForm;
import com.haoz.openwork.den.module.auth.domain.vo.DenAcceptInviteVO;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 员工自助接受组织邀请激活账号页面（GET /invite）与提交接口（POST /v1/auth/accept-invite）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequiredArgsConstructor
public class DenInviteController {

    private final DenOrganizationFacade organizationFacade;

    /**
     * 被邀请员工提交姓名与密码完成账号激活并加入组织（无需登录）。
     */
    @PostMapping("/v1/auth/accept-invite")
    public DenAcceptInviteVO acceptInvite(@Valid @RequestBody DenAcceptInviteForm form) {
        DenOrganizationMemberEntity member = organizationFacade.acceptInvite(
                form.getToken(), form.getDisplayName(), form.getPassword());
        return DenAcceptInviteVO.builder()
                .memberId(member.getId())
                .organizationId(member.getOrganizationId())
                .userId(member.getUserId())
                .role(member.getRole())
                .build();
    }

    /**
     * 内置自包含的员工邀请激活网页：员工点开管理员发的链接即可设密码并直接去登录。
     */
    @GetMapping(value = "/invite", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> invitePage() {
        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>接受邀请 - Haoz Work</title>
                  <style>
                    body { font-family: -apple-system, BlinkMacSystemFont, sans-serif; background: #f5f7fb; display: flex; justify-content: center; align-items: center; min-height: 100vh; margin: 0; }
                    .card { background: #fff; padding: 32px; border-radius: 12px; width: 380px; box-shadow: 0 8px 24px rgba(0,0,0,0.08); }
                    h2 { margin: 0 0 8px; font-size: 20px; color: #111827; }
                    p { margin: 0 0 20px; font-size: 13px; color: #6b7280; }
                    label { display: block; font-size: 13px; color: #374151; margin-bottom: 6px; }
                    input { width: 100%; box-sizing: border-box; padding: 10px 12px; border: 1px solid #d1d5db; border-radius: 8px; margin-bottom: 16px; font-size: 14px; }
                    button { width: 100%; padding: 10px; background: #111827; color: #fff; border: none; border-radius: 8px; font-size: 14px; cursor: pointer; }
                    .msg { margin-top: 12px; font-size: 13px; color: #dc2626; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <h2>激活您的 Haoz Work 账号</h2>
                    <p>设置姓名与登录密码即可加入企业组织</p>
                    <form id="f">
                      <label>您的姓名</label>
                      <input id="name" type="text" required placeholder="例如：张三" />
                      <label>设置登录密码（至少 6 位）</label>
                      <input id="pwd" type="password" required minlength="6" placeholder="请输入密码" />
                      <button type="submit">激活并加入组织</button>
                      <div class="msg" id="msg"></div>
                    </form>
                  </div>
                  <script>
                    document.getElementById('f').addEventListener('submit', async (e) => {
                      e.preventDefault();
                      const msg = document.getElementById('msg');
                      msg.style.color = '#dc2626';
                      msg.textContent = '';
                      const token = new URLSearchParams(window.location.search).get('token') || '';
                      if (!token) { msg.textContent = '邀请链接缺少 token 参数，请联系管理员重新生成。'; return; }
                      const resp = await fetch('/v1/auth/accept-invite', {
                        method: 'POST', headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({
                          token,
                          displayName: document.getElementById('name').value.trim(),
                          password: document.getElementById('pwd').value
                        })
                      });
                      const data = await resp.json();
                      if (!resp.ok) { msg.textContent = data.message || '激活失败'; return; }
                      msg.style.color = '#059669';
                      msg.innerHTML = '激活成功！<a href="/login">点击前往登录页</a>';
                    });
                  </script>
                </body>
                </html>
                """;
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html;charset=UTF-8")).body(html);
    }
}
