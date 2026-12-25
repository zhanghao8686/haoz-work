package com.haoz.openwork.den.module.relay;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.config.DenAuthInterceptor;
import com.haoz.openwork.den.config.DenSessionResolver;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * WebSocket 中继握手鉴权拦截器（/v1/relay/ws）。
 * 握手阶段校验 Den Bearer Token、组织与设备归属、设备未断开状态以及组织远程访问策略上限。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DenRelayHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_ORGANIZATION_ID = "relay.organizationId";
    public static final String ATTR_USER_ID = "relay.userId";
    public static final String ATTR_DEVICE_ID = "relay.deviceId";
    public static final String ATTR_EFFECTIVE_MODE = "relay.effectiveMode";

    private static final String BEARER_PREFIX = "Bearer ";

    private final ObjectProvider<DenSessionResolver> sessionResolverProvider;
    private final DenRemoteDeviceService deviceService;
    private final DenOrganizationFacade organizations;

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
        Map<String, String> queryParams = UriComponentsBuilder.fromUri(request.getURI())
                .build()
                .getQueryParams()
                .toSingleValueMap();

        String rawToken = extractToken(request.getHeaders(), queryParams);
        if (!StringUtils.hasText(rawToken)) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        String headerOrgId = firstNonBlank(
                request.getHeaders().getFirst(DenAuthInterceptor.ORG_ID_HEADER),
                queryParams.get("organizationId"));
        String deviceId = trimToNull(queryParams.get("deviceId"));
        if (!StringUtils.hasText(deviceId)) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }

        DenSessionResolver resolver = sessionResolverProvider.getIfAvailable();
        if (resolver == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        try {
            Optional<DenRequestContext> ctxOpt = resolver.resolve(rawToken, headerOrgId);
            if (ctxOpt.isEmpty()) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            DenRequestContext ctx = ctxOpt.get();
            if (organizations.managedWork(ctx.getOrganizationId()) == DenOrganizationFacade.ManagedWork.DISABLED) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            String effectiveMode = deviceService.verifyDeviceForRelay(ctx.getOrganizationId(), ctx.getUserId(), deviceId);

            attributes.put(ATTR_ORGANIZATION_ID, ctx.getOrganizationId());
            attributes.put(ATTR_USER_ID, ctx.getUserId());
            attributes.put(ATTR_DEVICE_ID, deviceId);
            attributes.put(ATTR_EFFECTIVE_MODE, effectiveMode);
            return true;
        } catch (DenApiException ex) {
            HttpStatus status = HttpStatus.resolve(ex.getHttpStatus());
            response.setStatusCode(status != null ? status : HttpStatus.FORBIDDEN);
            log.info("Relay handshake rejected for device {}: {} ({})", deviceId, ex.getCode(), ex.getMessage());
            return false;
        } catch (Exception ex) {
            response.setStatusCode(HttpStatus.INTERNAL_SERVER_ERROR);
            log.warn("Relay handshake error for device {}: {}", deviceId, ex.getMessage());
            return false;
        }
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception) {
        // 无额外处理
    }

    private String extractToken(HttpHeaders headers, Map<String, String> queryParams) {
        List<String> authList = headers.get(HttpHeaders.AUTHORIZATION);
        if (authList != null) {
            for (String auth : authList) {
                if (auth != null && auth.startsWith(BEARER_PREFIX)) {
                    String token = auth.substring(BEARER_PREFIX.length()).trim();
                    if (!token.isEmpty()) {
                        return token;
                    }
                }
            }
        }
        return trimToNull(queryParams.get("token"));
    }

    private String firstNonBlank(String a, String b) {
        String ta = trimToNull(a);
        return ta != null ? ta : trimToNull(b);
    }

    private String trimToNull(String val) {
        if (val == null) {
            return null;
        }
        String t = val.trim();
        return t.isEmpty() ? null : t;
    }
}
