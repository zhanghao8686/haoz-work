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
 * 控制面账号登录、会话与组织上下文接口（强类型 Form/VO，严格遵循 MIT 客户端根 JSON 契约）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class DenAuthController {

    private final DenAuthService authService;

    @PostMapping("/auth/login")
    public DenLoginVO login(@Valid @RequestBody DenLoginForm form) {
        return authService.loginWithPassword(form.getEmail(), form.getPassword(), form.getClientType());
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        authService.revokeSession(ctx.getSessionId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public DenMeVO me() {
        return authService.getCurrentUserInfo(DenRequestContextHolder.require());
    }

    @GetMapping("/me/orgs")
    public DenMeOrgsVO myOrgs() {
        return authService.listMyOrganizations(DenRequestContextHolder.require());
    }

    @PostMapping("/me/active-organization")
    public DenSwitchOrgVO switchOrgPost(@RequestBody DenSwitchOrgForm form) {
        return authService.switchActiveOrganization(DenRequestContextHolder.require(), form.getOrganizationId(), form.getOrganizationSlug());
    }

    @PutMapping("/me/active-organization")
    public DenSwitchOrgVO switchOrgPut(@RequestBody DenSwitchOrgForm form) {
        return authService.switchActiveOrganization(DenRequestContextHolder.require(), form.getOrganizationId(), form.getOrganizationSlug());
    }

    @GetMapping("/org")
    public DenCurrentOrgVO currentOrg() {
        return authService.getCurrentOrganizationContext(DenRequestContextHolder.require());
    }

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
