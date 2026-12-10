package com.haoz.openwork.den.module.policy.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.policy.domain.entity.DenDesktopPolicyEntity;
import com.haoz.openwork.den.module.policy.domain.form.DenPublishPolicyForm;
import com.haoz.openwork.den.module.policy.domain.vo.DenDesktopConfigVO;
import com.haoz.openwork.den.module.policy.domain.vo.DenDesktopPolicyVersionVO;
import com.haoz.openwork.den.module.policy.domain.vo.DenDesktopPolicyVersionsVO;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 桌面安全策略发布与客户端拉取接口（强类型 Form/VO）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequiredArgsConstructor
public class DenDesktopPolicyController {

    private final DenDesktopPolicyService policyService;

    /**
     * MIT 客户端与本地 Server 拉取当前活跃组织最新生效的桌面安全策略。
     */
    @GetMapping("/v1/me/desktop-config")
    public DenDesktopConfigVO getMyDesktopConfig() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return policyService.getEffectiveDesktopConfig(ctx.getOrganizationId());
    }

    /**
     * 组织管理员发布新版本桌面安全策略。
     */
    @PostMapping("/v1/org/desktop-policy")
    public DenDesktopPolicyVersionVO publishDesktopPolicy(@RequestBody DenPublishPolicyForm form) {
        DenRequestContext ctx = requireAdmin();
        boolean sandboxOnly = Boolean.TRUE.equals(form.getSandboxOnly());
        boolean allowLocalProviderKeys = Boolean.TRUE.equals(form.getAllowLocalProviderKeys());
        Map<String, Object> extra = form.getPolicy() != null ? form.getPolicy() : Map.of();

        DenDesktopPolicyEntity published = policyService.publishPolicy(
                ctx.getOrganizationId(), sandboxOnly, allowLocalProviderKeys, extra, ctx.getUserId());
        return DenDesktopPolicyVersionVO.builder()
                .id(published.getId())
                .organizationId(published.getOrganizationId())
                .version(published.getVersion())
                .active(published.getActiveFlag())
                .sandboxOnly(published.getSandboxOnlyFlag())
                .allowLocalProviderKeys(published.getAllowLocalProviderKeysFlag())
                .publishedAt(published.getPublishedAt())
                .build();
    }

    /**
     * 组织管理员查看桌面安全策略版本历史。
     */
    @GetMapping("/v1/org/desktop-policy/versions")
    public DenDesktopPolicyVersionsVO listDesktopPolicyVersions() {
        DenRequestContext ctx = requireAdmin();
        List<DenDesktopPolicyVersionVO> items = policyService.listVersions(ctx.getOrganizationId()).stream()
                .map(p -> DenDesktopPolicyVersionVO.builder()
                        .id(p.getId())
                        .version(p.getVersion())
                        .active(p.getActiveFlag())
                        .sandboxOnly(p.getSandboxOnlyFlag())
                        .allowLocalProviderKeys(p.getAllowLocalProviderKeysFlag())
                        .publishedAt(p.getPublishedAt())
                        .build())
                .toList();
        return DenDesktopPolicyVersionsVO.builder().versions(items).build();
    }

    private DenRequestContext requireAdmin() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可管理桌面策略");
        }
        return ctx;
    }
}
