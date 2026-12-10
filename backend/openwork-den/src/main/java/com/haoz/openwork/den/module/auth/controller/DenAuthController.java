package com.haoz.openwork.den.module.auth.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.den.module.auth.domain.form.DenLoginForm;
import com.haoz.openwork.den.module.auth.domain.form.DenSwitchOrgForm;
import com.haoz.openwork.den.module.auth.domain.vo.DenAppVersionVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenCurrentOrgVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenLoginVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenMeOrgsVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenMeVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenSwitchOrgVO;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 员工登录、退出、个人信息与组织切换接口（供桌面端和 Web 客户端调用）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DenAuthController {

    private final DenAuthService authService;

    /**
     * 邮箱密码登录：校验账号密码并返回登录令牌、用户信息和默认组织。
     */
    @PostMapping("/auth/login")
    public DenLoginVO login(@Valid @RequestBody DenLoginForm form) {
        return authService.loginWithPassword(form.getEmail(), form.getPassword(), form.getClientType());
    }

    /**
     * 退出登录：让当前使用的登录令牌立即失效。
     */
    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        authService.revokeSession(ctx.getSessionId());
        return ResponseEntity.noContent().build();
    }

    /**
     * 查询当前登录员工的基本信息和当前所在组织。
     */
    @GetMapping("/me")
    public DenMeVO me() {
        return authService.getCurrentUserInfo(DenRequestContextHolder.require());
    }

    /**
     * 查询当前员工加入的所有有效组织列表。
     */
    @GetMapping("/me/orgs")
    public DenMeOrgsVO myOrgs() {
        return authService.listMyOrganizations(DenRequestContextHolder.require());
    }

    /**
     * 切换当前正在使用的组织（POST 方式）。
     */
    @PostMapping("/me/active-organization")
    public DenSwitchOrgVO switchOrgPost(@RequestBody DenSwitchOrgForm form) {
        return authService.switchActiveOrganization(DenRequestContextHolder.require(), form.getOrganizationId(), form.getOrganizationSlug());
    }

    /**
     * 切换当前正在使用的组织（PUT 方式，兼容不同版本客户端）。
     */
    @PutMapping("/me/active-organization")
    public DenSwitchOrgVO switchOrgPut(@RequestBody DenSwitchOrgForm form) {
        return authService.switchActiveOrganization(DenRequestContextHolder.require(), form.getOrganizationId(), form.getOrganizationSlug());
    }

    /**
     * 查询当前组织的详情、员工角色以及组织开启的功能开关。
     */
    @GetMapping("/org")
    public DenCurrentOrgVO currentOrg() {
        return authService.getCurrentOrganizationContext(DenRequestContextHolder.require());
    }

    /**
     * 客户端版本检查：告诉客户端当前最新版本和是否需要强制升级（无需登录）。
     */
    @GetMapping("/app-version")
    public DenAppVersionVO appVersion() {
        return DenAppVersionVO.builder()
                .version("1.0.0")
                .latestVersion("1.0.0")
                .minimumVersion("0.1.0")
                .updateRequired(false)
                .build();
    }
}
