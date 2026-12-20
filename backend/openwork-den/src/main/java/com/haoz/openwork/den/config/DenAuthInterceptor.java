package com.haoz.openwork.den.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.domain.vo.DenErrorVO;
import com.haoz.openwork.common.exception.DenApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.AsyncHandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 控制面（/v1/**）专属 Bearer 鉴权拦截器，与 sa-admin Sa-Token 彻底隔离。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Component
public class DenAuthInterceptor implements AsyncHandlerInterceptor {

    public static final String ORG_ID_HEADER = "x-openwork-org-id";
    private static final String BEARER_PREFIX = "Bearer ";

    private final ObjectProvider<DenSessionResolver> sessionResolverProvider;
    private final ObjectMapper objectMapper;

    public DenAuthInterceptor(ObjectProvider<DenSessionResolver> sessionResolverProvider, ObjectMapper objectMapper) {
        this.sessionResolverProvider = sessionResolverProvider;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            writeError(response, 401, "unauthorized", "Missing or invalid bearer token");
            return false;
        }
        String rawToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (rawToken.isEmpty()) {
            writeError(response, 401, "unauthorized", "Empty bearer token");
            return false;
        }
        DenSessionResolver resolver = sessionResolverProvider.getIfAvailable();
        if (resolver == null) {
            writeError(response, 401, "unauthorized", "Invalid bearer token");
            return false;
        }
        try {
            String headerOrgId = request.getHeader(ORG_ID_HEADER);
            Optional<DenRequestContext> ctx = resolver.resolve(rawToken, headerOrgId);
            if (ctx.isEmpty()) {
                writeError(response, 401, "unauthorized", "Session invalid or expired");
                return false;
            }
            DenRequestContextHolder.set(ctx.get());
            return true;
        } catch (DenApiException ex) {
            writeError(response, ex.getHttpStatus(), ex.getCode(), ex.getMessage());
            return false;
        }
    }

    /** 进入异步响应时原请求线程已可复用，不能等待异步线程结束才清理。 */
    @Override
    public void afterConcurrentHandlingStarted(HttpServletRequest request, HttpServletResponse response, Object handler) {
        DenRequestContextHolder.clear();
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        DenRequestContextHolder.clear();
    }

    private void writeError(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(DenErrorVO.of(code, message)));
    }
}
