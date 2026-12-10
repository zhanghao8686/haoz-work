package com.haoz.openwork.den.module.policy.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.policy.domain.entity.DenDesktopPolicyEntity;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 桌面安全策略发布与客户端拉取接口。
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
    public Map<String, Object> getMyDesktopConfig() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return policyService.getEffectiveDesktopConfig(ctx.getOrganizationId());
    }

    /**
     * 组织管理员发布新版本桌面安全策略。
     */
    @PostMapping("/v1/org/desktop-policy")
    @SuppressWarnings("unchecked")
    public Map<String, Object> publishDesktopPolicy(@RequestBody Map<String, Object> body) {
        DenRequestContext ctx = requireAdmin();
        boolean sandboxOnly = Boolean.TRUE.equals(body.get("sandboxOnly"));
        boolean allowLocalProviderKeys = Boolean.TRUE.equals(body.get("allowLocalProviderKeys"));
        Map<String, Object> extra = body.get("policy") instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();

        DenDesktopPolicyEntity published = policyService.publishPolicy(
                ctx.getOrganizationId(), sandboxOnly, allowLocalProviderKeys, extra, ctx.getUserId());
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("id", published.getId());
        resp.put("organizationId", published.getOrganizationId());
        resp.put("version", published.getVersion());
        resp.put("active", published.getActiveFlag());
        resp.put("sandboxOnly", published.getSandboxOnlyFlag());
        resp.put("allowLocalProviderKeys", published.getAllowLocalProviderKeysFlag());
        resp.put("publishedAt", published.getPublishedAt());
        return resp;
    }

    /**
     * 组织管理员查看桌面安全策略版本历史。
     */
    @GetMapping("/v1/org/desktop-policy/versions")
    public Map<String, Object> listDesktopPolicyVersions() {
        DenRequestContext ctx = requireAdmin();
        List<Map<String, Object>> items = policyService.listVersions(ctx.getOrganizationId()).stream()
                .map(p -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", p.getId());
                    item.put("version", p.getVersion());
                    item.put("active", p.getActiveFlag());
                    item.put("sandboxOnly", p.getSandboxOnlyFlag());
                    item.put("allowLocalProviderKeys", p.getAllowLocalProviderKeysFlag());
                    item.put("publishedAt", p.getPublishedAt());
                    return item;
                })
                .toList();
        return Map.of("versions", items);
    }

    private DenRequestContext requireAdmin() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可管理桌面策略");
        }
        return ctx;
    }
}
