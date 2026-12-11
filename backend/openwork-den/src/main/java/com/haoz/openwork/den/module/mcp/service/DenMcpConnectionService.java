package com.haoz.openwork.den.module.mcp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.mcp.dao.DenMcpConnectionDao;
import com.haoz.openwork.den.module.mcp.dao.DenMcpCredentialDao;
import com.haoz.openwork.den.module.mcp.domain.entity.DenMcpConnectionEntity;
import com.haoz.openwork.den.module.mcp.domain.entity.DenMcpCredentialEntity;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpConnectionSaveForm;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpCheckVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpDiscoverVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpPresetVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 企业受管 MCP 连接管理、能力探测（含 SSRF 防护）与连通性校验服务。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenMcpConnectionService {

    private static final Set<String> VALID_TRANSPORTS = Set.of("streamable_http", "sse");
    private static final Set<String> VALID_AUTH_MODES = Set.of("none", "shared_api_key", "member_api_key", "member_oauth");
    private static final Set<String> BLOCKED_METADATA_HOSTS = Set.of(
            "169.254.169.254", "metadata.google.internal", "metadata.goog", "100.100.100.200");

    private final DenMcpConnectionDao connectionDao;
    private final DenMcpCredentialDao credentialDao;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /**
     * 查询组织下的受管 MCP 连接列表（脱敏视图，附带当前员工凭据就绪状态）。
     */
    public List<DenMcpConnectionVO> listConnections(String orgId, String userId, boolean onlyEnabled) {
        LambdaQueryWrapper<DenMcpConnectionEntity> wrapper = new LambdaQueryWrapper<DenMcpConnectionEntity>()
                .eq(DenMcpConnectionEntity::getOrganizationId, orgId)
                .orderByDesc(DenMcpConnectionEntity::getUpdateTime);
        if (onlyEnabled) {
            wrapper.apply("enabled = TRUE");
        }
        List<DenMcpConnectionEntity> list = connectionDao.selectList(wrapper);
        return list.stream().map(e -> toSafeView(e, userId)).toList();
    }

    /**
     * 按 ID 获取组织下的单个 MCP 连接（防跨租户访问）。
     */
    public DenMcpConnectionEntity requireByOrg(String orgId, String connectionId) {
        DenMcpConnectionEntity entity = connectionDao.selectOne(new LambdaQueryWrapper<DenMcpConnectionEntity>()
                .eq(DenMcpConnectionEntity::getId, connectionId)
                .eq(DenMcpConnectionEntity::getOrganizationId, orgId));
        if (entity == null) {
            throw DenApiException.notFound("MCP 连接不存在");
        }
        return entity;
    }

    /**
     * 新增或按 slug 幂等更新企业受管 MCP 连接。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenMcpConnectionVO saveConnection(String orgId, DenMcpConnectionSaveForm form, String actorId) {
        if (form == null || StringUtils.isBlank(form.getName()) || StringUtils.isBlank(form.getEndpointUrl())) {
            throw DenApiException.badRequest("invalid_mcp_connection", "请填写 MCP 连接名称与端点地址");
        }
        validateEndpointUrl(form.getEndpointUrl());

        String transport = StringUtils.isBlank(form.getTransportType()) ? "streamable_http" : form.getTransportType().trim().toLowerCase(Locale.ROOT);
        if (!VALID_TRANSPORTS.contains(transport)) {
            throw DenApiException.badRequest("invalid_transport", "传输类型仅支持 streamable_http 或 sse");
        }
        String authMode = StringUtils.isBlank(form.getAuthMode()) ? "none" : form.getAuthMode().trim().toLowerCase(Locale.ROOT);
        if (!VALID_AUTH_MODES.contains(authMode)) {
            throw DenApiException.badRequest("invalid_auth_mode", "不支持的鉴权模式：" + authMode);
        }

        String slug = StringUtils.isNotBlank(form.getSlug())
                ? form.getSlug().trim().toLowerCase(Locale.ROOT)
                : form.getName().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");

        DenMcpConnectionEntity existing = connectionDao.selectOne(new LambdaQueryWrapper<DenMcpConnectionEntity>()
                .eq(DenMcpConnectionEntity::getOrganizationId, orgId)
                .eq(DenMcpConnectionEntity::getSlug, slug));

        DenMcpConnectionEntity entity = existing != null ? existing : new DenMcpConnectionEntity();
        if (existing == null) {
            entity.setId(UlidGenerator.nextId("mcp"));
            entity.setOrganizationId(orgId);
            entity.setSlug(slug);
            entity.setKeyVersion("v" + cryptoService.getCurrentVersion());
        }
        entity.setName(form.getName().trim());
        entity.setTransportType(transport);
        entity.setEndpointUrl(form.getEndpointUrl().trim());
        entity.setAuthMode(authMode);
        if (form.getOauthConfig() != null) {
            entity.setOauthConfigJson(toJson(form.getOauthConfig()));
        }
        if (StringUtils.isNotBlank(form.getOauthClientSecret())) {
            entity.setOauthClientSecretEnc(cryptoService.encrypt(form.getOauthClientSecret().trim()));
            entity.setKeyVersion("v" + cryptoService.getCurrentVersion());
        }
        entity.setEnabled(form.getEnabled() == null ? Boolean.TRUE : form.getEnabled());

        if (existing == null) {
            connectionDao.insert(entity);
        } else {
            connectionDao.updateById(entity);
        }

        auditLogService.record(orgId, actorId, "mcp_connection.save", "mcp_connection", entity.getId(),
                Map.of("slug", slug, "authMode", authMode, "enabled", entity.getEnabled()));
        return toSafeView(entity, actorId);
    }

    /**
     * 返回常用企业 MCP 预设模板清单。
     */
    public List<DenMcpPresetVO> listPresets() {
        return List.of(
                DenMcpPresetVO.builder().slug("context7").name("Context7 文档检索").transportType("streamable_http")
                        .endpointUrl("https://mcp.context7.com/mcp").authMode("shared_api_key")
                        .description("实时查询主流开源库官方文档与代码示例").build(),
                DenMcpPresetVO.builder().slug("github").name("GitHub 企业仓库").transportType("streamable_http")
                        .endpointUrl("https://api.githubcopilot.com/mcp/").authMode("member_oauth")
                        .description("检索代码仓库、Issue 与 Pull Request").build(),
                DenMcpPresetVO.builder().slug("linear").name("Linear 项目协同").transportType("sse")
                        .endpointUrl("https://mcp.linear.app/sse").authMode("member_oauth")
                        .description("读取与创建研发任务及迭代状态").build(),
                DenMcpPresetVO.builder().slug("notion").name("Notion 知识库").transportType("streamable_http")
                        .endpointUrl("https://mcp.notion.com/mcp").authMode("member_oauth")
                        .description("检索企业知识库文档与数据库页面").build(),
                DenMcpPresetVO.builder().slug("internal-http").name("自定义内网 MCP 服务").transportType("streamable_http")
                        .endpointUrl("http://127.0.0.1:8080/mcp").authMode("shared_api_key")
                        .description("接入公司自研业务系统 MCP 工具服务").build()
        );
    }

    /**
     * 服务端探测 MCP 端点协议类型、可达性与 OAuth 元数据（内置 SSRF 拦截）。
     */
    public DenMcpDiscoverVO discoverEndpoint(String endpointUrl) {
        URI uri = validateEndpointUrl(endpointUrl);
        try {
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "application/json, text/event-stream")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            int status = resp.statusCode();
            String contentType = resp.headers().firstValue("content-type").orElse("");
            String transport = contentType.contains("text/event-stream") || uri.getPath().endsWith("/sse")
                    ? "sse" : "streamable_http";
            boolean oauthDetected = status == 401
                    && resp.headers().firstValue("www-authenticate").orElse("").toLowerCase(Locale.ROOT).contains("bearer");

            Map<String, Object> oauthMeta = probeWellKnownOAuth(uri);
            if (oauthMeta != null && !oauthMeta.isEmpty()) {
                oauthDetected = true;
            }
            boolean reachable = status > 0 && status < 500;
            return DenMcpDiscoverVO.builder()
                    .reachable(reachable)
                    .httpStatus(status)
                    .transportType(transport)
                    .oauthDetected(oauthDetected)
                    .oauthMetadata(oauthMeta)
                    .message(reachable ? "探测成功" : "目标端点返回服务端异常 HTTP " + status)
                    .build();
        } catch (Exception ex) {
            return DenMcpDiscoverVO.builder()
                    .reachable(false)
                    .httpStatus(0)
                    .transportType("streamable_http")
                    .oauthDetected(false)
                    .message("无法连接目标端点：" + ex.getMessage())
                    .build();
        }
    }

    /**
     * 校验指定受管 MCP 连接的实时连通性。
     */
    public DenMcpCheckVO checkConnection(String orgId, String connectionId) {
        DenMcpConnectionEntity entity = requireByOrg(orgId, connectionId);
        URI uri = validateEndpointUrl(entity.getEndpointUrl());
        long start = System.currentTimeMillis();
        try {
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            long elapsed = System.currentTimeMillis() - start;
            int status = resp.statusCode();
            boolean ok = status > 0 && status < 500;
            return DenMcpCheckVO.builder()
                    .connectionId(connectionId)
                    .reachable(ok)
                    .httpStatus(status)
                    .latencyMs(elapsed)
                    .message(ok ? "连接正常" : "远端返回 HTTP " + status)
                    .build();
        } catch (Exception ex) {
            return DenMcpCheckVO.builder()
                    .connectionId(connectionId)
                    .reachable(false)
                    .httpStatus(0)
                    .latencyMs(System.currentTimeMillis() - start)
                    .message("连接失败：" + ex.getMessage())
                    .build();
        }
    }

    /**
     * 转为脱敏展示 VO（结合凭据状态计算 credentialStatus）。
     */
    public DenMcpConnectionVO toSafeView(DenMcpConnectionEntity entity, String userId) {
        boolean hasShared = credentialDao.selectCount(new LambdaQueryWrapper<DenMcpCredentialEntity>()
                .eq(DenMcpCredentialEntity::getConnectionId, entity.getId())
                .eq(DenMcpCredentialEntity::getScopeType, "shared")
                .eq(DenMcpCredentialEntity::getStatus, "active")) > 0;
        boolean hasMember = StringUtils.isNotBlank(userId) && credentialDao.selectCount(new LambdaQueryWrapper<DenMcpCredentialEntity>()
                .eq(DenMcpCredentialEntity::getConnectionId, entity.getId())
                .eq(DenMcpCredentialEntity::getScopeType, "member")
                .eq(DenMcpCredentialEntity::getUserId, userId)
                .eq(DenMcpCredentialEntity::getStatus, "active")) > 0;

        String credStatus;
        if ("none".equals(entity.getAuthMode())) {
            credStatus = "ready";
        } else if ("shared_api_key".equals(entity.getAuthMode())) {
            credStatus = hasShared ? "ready" : "org_credential_missing";
        } else {
            credStatus = hasMember ? "ready" : "member_auth_required";
        }

        return DenMcpConnectionVO.builder()
                .id(entity.getId())
                .organizationId(entity.getOrganizationId())
                .name(entity.getName())
                .slug(entity.getSlug())
                .transportType(entity.getTransportType())
                .endpointUrl(entity.getEndpointUrl())
                .authMode(entity.getAuthMode())
                .credentialStatus(credStatus)
                .hasSharedCredential(hasShared)
                .hasMemberCredential(hasMember)
                .oauthConfig(parseJsonMap(entity.getOauthConfigJson()))
                .enabled(Boolean.TRUE.equals(entity.getEnabled()))
                .updateTime(entity.getUpdateTime())
                .build();
    }

    /**
     * 校验 URL 合法性并拦截云元数据地址防 SSRF。
     */
    public URI validateEndpointUrl(String rawUrl) {
        if (StringUtils.isBlank(rawUrl)) {
            throw DenApiException.badRequest("invalid_endpoint_url", "端点 URL 不能为空");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw DenApiException.badRequest("invalid_endpoint_url", "端点 URL 格式非法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw DenApiException.badRequest("invalid_endpoint_url", "端点 URL 仅支持 http 或 https 协议");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (StringUtils.isBlank(host) || BLOCKED_METADATA_HOSTS.contains(host) || host.startsWith("169.254.")) {
            throw DenApiException.badRequest("blocked_endpoint_host", "出于安全策略，禁止访问云厂商元数据或链路本地地址");
        }
        return uri;
    }

    private Map<String, Object> probeWellKnownOAuth(URI endpointUri) {
        try {
            URI wellKnown = new URI(endpointUri.getScheme(), null, endpointUri.getHost(), endpointUri.getPort(),
                    "/.well-known/oauth-authorization-server", null, null);
            HttpRequest req = HttpRequest.newBuilder(wellKnown).timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && StringUtils.isNotBlank(resp.body())) {
                return objectMapper.readValue(resp.body(), new TypeReference<>() {});
            }
        } catch (Exception ignored) {
            // 无 well-known 元数据时静默忽略
        }
        return null;
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化 JSON 失败", ex);
        }
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return null;
        }
    }
}
