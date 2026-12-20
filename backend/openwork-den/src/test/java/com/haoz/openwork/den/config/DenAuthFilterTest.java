package com.haoz.openwork.den.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 控制面（/v1/**）Bearer 鉴权拦截器隔离行为单元测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
class DenAuthFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldReturnRealHttp401WhenMissingBearerToken() throws Exception {
        @SuppressWarnings("unchecked")
        ObjectProvider<DenSessionResolver> provider = mock(ObjectProvider.class);
        DenAuthInterceptor interceptor = new DenAuthInterceptor(provider, objectMapper);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/me");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(req, resp, new Object());
        assertFalse(allowed);
        assertEquals(401, resp.getStatus(), "未登录必须返回真实 HTTP 401 而非 ResponseDTO 200");
        assertTrue(resp.getContentAsString().contains("\"code\":\"unauthorized\""));
        assertNull(DenRequestContextHolder.get());
    }

    @Test
    void shouldPopulateAndClearContextWhenTokenValid() throws Exception {
        DenSessionResolver resolver = (rawToken, headerOrgId) -> Optional.of(
                DenRequestContext.builder()
                        .sessionId("ses_01")
                        .userId("usr_01")
                        .email("alice@example.com")
                        .organizationId(headerOrgId != null ? headerOrgId : "org_01")
                        .role("owner")
                        .build()
        );
        @SuppressWarnings("unchecked")
        ObjectProvider<DenSessionResolver> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(resolver);
        DenAuthInterceptor interceptor = new DenAuthInterceptor(provider, objectMapper);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/me");
        req.addHeader("Authorization", "Bearer test-token-123");
        req.addHeader(DenAuthInterceptor.ORG_ID_HEADER, "org_custom");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, resp, new Object()));
        assertEquals("usr_01", DenRequestContextHolder.require().getUserId());
        assertEquals("org_custom", DenRequestContextHolder.require().getOrganizationId());

        interceptor.afterCompletion(req, resp, new Object(), null);
        assertNull(DenRequestContextHolder.get(), "请求结束后必须清理 ThreadLocal 上下文");
        assertTrue(interceptor.preHandle(req, resp, new Object()));
        ((org.springframework.web.servlet.AsyncHandlerInterceptor) interceptor)
                .afterConcurrentHandlingStarted(req, resp, new Object());
        assertNull(DenRequestContextHolder.get(), "异步调度后不能把身份留在原线程");
    }
}
