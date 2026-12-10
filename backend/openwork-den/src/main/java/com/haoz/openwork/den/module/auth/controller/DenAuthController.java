package com.haoz.openwork.den.module.auth.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.den.module.auth.domain.form.DenLoginForm;
import com.haoz.openwork.den.module.auth.domain.form.DenSwitchOrgForm;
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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 控制面账号登录、会话与组织上下文接口（严格遵循 MIT 客户端契约，不使用 ResponseDTO 包装）。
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
    public Map<String, Object> login(@Valid @RequestBody DenLoginForm form) {
        return authService.loginWithPassword(form.getEmail(), form.getPassword(), form.getClientType());
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        authService.revokeSession(ctx.getSessionId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        return authService.getCurrentUserInfo(DenRequestContextHolder.require());
    }

    @GetMapping("/me/orgs")
    public Map<String, Object> myOrgs() {
        return authService.listMyOrganizations(DenRequestContextHolder.require());
    }

    @PostMapping("/me/active-organization")
    public Map<String, Object> switchOrgPost(@RequestBody DenSwitchOrgForm form) {
        return authService.switchActiveOrganization(DenRequestContextHolder.require(), form.getOrganizationId(), form.getOrganizationSlug());
    }

    @PutMapping("/me/active-organization")
    public Map<String, Object> switchOrgPut(@RequestBody DenSwitchOrgForm form) {
        return authService.switchActiveOrganization(DenRequestContextHolder.require(), form.getOrganizationId(), form.getOrganizationSlug());
    }

    @GetMapping("/org")
    public Map<String, Object> currentOrg() {
        return authService.getCurrentOrganizationContext(DenRequestContextHolder.require());
    }

    @GetMapping("/app-version")
    public Map<String, Object> appVersion() {
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("version", "1.0.0");
        version.put("latestVersion", "1.0.0");
        version.put("minimumVersion", "0.1.0");
        version.put("updateRequired", false);
        return version;
    }
}
