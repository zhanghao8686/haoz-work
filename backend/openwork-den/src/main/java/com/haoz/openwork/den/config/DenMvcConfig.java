package com.haoz.openwork.den.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 控制面（/v1/**）Web MVC 拦截器注册，公开认证接口显式放行。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Configuration
@RequiredArgsConstructor
public class DenMvcConfig implements WebMvcConfigurer {

    private final DenAuthInterceptor denAuthInterceptor;
    private final ManagedWorkInterceptor managedWorkInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(denAuthInterceptor)
                .addPathPatterns("/v1/**")
                .excludePathPatterns(
                        "/v1/auth/login",
                        "/v1/auth/accept-invite",
                        "/v1/auth/desktop-handoff/exchange",
                        "/v1/auth/sso/**",
                        "/v1/mcp-connections/oauth/callback",
                        "/v1/relay/ws",
                        "/v1/app-version",
                        "/v1/features"
                );
        registry.addInterceptor(managedWorkInterceptor)
                .addPathPatterns("/v1/kb/**", "/v1/mcp-connections/**", "/v1/plugins/**", "/v1/resolved-plugins",
                        "/v1/marketplaces/**", "/v1/org/resources", "/v1/tool-approvals/**", "/v1/config-objects/**", "/v1/me/library/**",
                        "/v1/relay/**", "/v1/remote-devices/**", "/v1/computers/**")
                .excludePathPatterns("/v1/relay/ws", "/v1/mcp-connections/oauth/callback");
    }
}
