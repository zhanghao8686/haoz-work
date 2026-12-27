package com.haoz.openwork.den.config;

import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade.ManagedWork;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 在 Bearer 鉴权后按 Spring 实际匹配的路由限制首批入口，不依赖菜单隐藏。
 *
 * @author haoz
 * @date 2026-12-20
 */
@Component
@RequiredArgsConstructor
public class ManagedWorkInterceptor implements HandlerInterceptor {
    private final DenOrganizationFacade organizations;

    /** 未开通不允许获取知识；已纳入试点的组织不可通过旧入口执行工具。 */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equals(request.getMethod())) {
            return true;
        }
        var ctx = DenRequestContextHolder.require();
        var mode = organizations.managedWork(ctx.getOrganizationId());
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        boolean knowledge = route.startsWith("/v1/kb/");
        boolean isGet = "GET".equals(request.getMethod());
        boolean deviceOrLibrary = route.startsWith("/v1/computers")
                || route.startsWith("/v1/remote-devices")
                || route.startsWith("/v1/me/library");
        boolean readOnlyCatalog = isGet && ("/v1/mcp-connections".equals(route)
                || route.startsWith("/v1/plugins")
                || "/v1/resolved-plugins".equals(route)
                || route.startsWith("/v1/marketplaces"));
        boolean allowed = knowledge
                ? mode == ManagedWork.KNOWLEDGE
                : (deviceOrLibrary || readOnlyCatalog)
                    ? mode != ManagedWork.DISABLED
                    : mode == ManagedWork.LEGACY;
        if (route.startsWith("/v1/tool-approvals")) {
            allowed = allowed && organizations.toolApprovalsEnabled(ctx.getOrganizationId());
        }
        if (!allowed) {
            throw new DenApiException(403, "feature_disabled", "当前组织未开放此功能");
        }
        response.setHeader("Cache-Control", "no-store");
        return true;
    }
}
