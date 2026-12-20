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
        boolean connections = "/v1/mcp-connections".equals(route) && "GET".equals(request.getMethod());
        // 旧 ask 直连模型；在受管推理链路完成前不允许回退到该实现。
        if (knowledge ? mode != ManagedWork.KNOWLEDGE || route.equals("/v1/kb/ask")
                : !connections && mode != ManagedWork.LEGACY) {
            throw new DenApiException(403, "feature_disabled", "当前组织未开放此功能");
        }
        response.setHeader("Cache-Control", "no-store");
        return true;
    }
}
