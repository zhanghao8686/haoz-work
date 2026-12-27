package com.haoz.openwork.den.module.plugin.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.mcp.service.DenMcpConnectionService;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginAccessGrantForm;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginSaveForm;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginAccessVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 在员工端协议和原有插件、成员及授权模型间转换，鉴权与落库仍复用插件服务。
 *
 * @author haoz
 * @date 2026-12-27
 */
@Service
@RequiredArgsConstructor
public class DenPluginClientService {
    private static final Set<String> TEXT = Set.of("skill", "agent", "command");
    private final DenPluginService plugins;
    private final DenOrganizationFacade organizations;
    private final DenMcpConnectionService connections;
    private final ObjectMapper json;

    /** 新客户端的创建请求没有稳定 slug，不能用重名覆盖另一个插件及其既有授权。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(DenRequestContext ctx, JsonNode body) {
        if (!body.isObject()) throw unsupported();
        DenPluginSaveForm form;
        if (body.has("components") || body.has("orgWide")) {
            if (!body.path("components").isArray() || body.path("components").isEmpty()
                    || !body.path("orgWide").isBoolean() || body.has("accessMode") || body.has("slug")
                    || body.has("configObjects") || body.has("mcpConnectionIds") || body.has("manifest")) {
                throw unsupported();
            }
            form = new DenPluginSaveForm();
            form.setSlug(UlidGenerator.nextId("desktop"));
            form.setName(body.path("name").textValue());
            form.setDescription(body.path("description").textValue());
            form.setAccessMode(body.get("orgWide").booleanValue() ? "org_all" : "restricted");
            String market = body.path("marketplaceId").textValue();
            if (market != null && plugins.listMarketplaces(ctx.getOrganizationId(), "active").stream()
                    .noneMatch(item -> market.equals(item.getId()))) throw DenApiException.notFound("插件市场不存在");
            form.setMarketplaceId(market);
            List<Map<String, Object>> objects = new ArrayList<>();
            for (JsonNode component : body.get("components")) objects.add(component(component));
            form.setConfigObjects(objects);
        } else {
            try {
                form = json.convertValue(body, DenPluginSaveForm.class);
            } catch (IllegalArgumentException ex) {
                throw unsupported();
            }
        }
        var saved = plugins.savePlugin(ctx.getOrganizationId(), form, ctx.getUserId());
        return withItem(saved);
    }

    /** 只接受有正文的文本文件或无密钥的单个远端连接，拒绝把认证配置写进插件 JSON。 */
    private Map<String, Object> component(JsonNode node) {
        var input = node.path("input");
        var meta = input.path("metadata");
        String title = meta.path("name").asText("").trim();
        String kind = node.path("type").asText("");
        if (title.isEmpty()) throw unsupported();
        Map<String, Object> version = new LinkedHashMap<>();
        version.put("id", UlidGenerator.nextId("ver"));
        if (TEXT.contains(kind)) {
            String source = input.path("rawSourceText").textValue();
            if (source == null || source.isBlank() || node.has("connection") || input.has("normalizedPayloadJson")) {
                throw unsupported();
            }
            version.put("rawSourceText", source);
        } else if ("mcp".equals(kind)) {
            var auth = node.path("connection");
            if (node.has("connection") && (!"none".equals(auth.path("authType").asText())
                    || auth.has("apiKey") || auth.has("oauthClient"))) throw unsupported();
            var servers = input.path("normalizedPayloadJson").path("mcpServers");
            if (!servers.isObject() || servers.size() != 1) throw unsupported();
            var entry = servers.fields().next();
            var server = entry.getValue();
            if (!"remote".equals(server.path("type").asText()) || server.size() != 2) throw unsupported();
            var uri = connections.validateEndpointUrl(server.path("url").asText(""));
            if (uri.getRawQuery() != null || uri.getUserInfo() != null || uri.getFragment() != null) throw unsupported();
            version.put("normalizedPayloadJson", Map.of("mcpServers", Map.of(entry.getKey(),
                    Map.of("type", "remote", "url", uri.toString()))));
        } else {
            throw unsupported();
        }
        return Map.of("id", UlidGenerator.nextId("cfg"), "objectType", kind, "title", title,
                "description", meta.path("description").asText(""), "latestVersion", version);
    }

    /** 直接按配置 ID 读版本也必须重新确认当前组织和授权。 */
    public Map<String, Object> latest(DenRequestContext ctx, String id) {
        var plugin = plugins.byComponent(ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), id, false);
        var version = uniqueFile(plugin, id).get("latestVersion");
        if (!(version instanceof Map<?, ?>)) throw DenApiException.notFound("尚无可读取版本");
        return Map.of("item", version);
    }

    /** 保留插件其余文件、共享范围和连接绑定，只替换目标文本文件的最新版本。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> edit(DenRequestContext ctx, String id, JsonNode body) {
        var plugin = plugins.byComponent(ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), id, true);
        var file = uniqueFile(plugin, id);
        String kind = String.valueOf(file.get("objectType"));
        if (!TEXT.contains(kind)) throw unsupported();
        var node = json.createObjectNode().put("type", kind);
        node.set("input", body.path("input"));
        var updated = component(node);
        file.put("latestVersion", updated.get("latestVersion"));
        file.put("title", updated.get("title"));
        file.put("description", updated.get("description"));
        plugins.updatePluginConfigOrMcp(ctx.getOrganizationId(), plugin.getId(), plugin.getConfigObjects(), null, ctx.getUserId());
        return Map.of("item", file.get("latestVersion"));
    }

    /** 防止重复配置 ID 导致读写不同对象。 */
    private Map<String, Object> uniqueFile(DenPluginVO plugin, String id) {
        var matches = plugin.getConfigObjects().stream().filter(file -> file != null && id.equals(file.get("id"))).toList();
        if (matches.size() != 1) throw DenApiException.notFound("未找到唯一的配置对象");
        return matches.get(0);
    }

    /** 组件格式不明确时不得回落到旧协议的默认全员共享。 */
    private DenApiException unsupported() {
        return DenApiException.badRequest("unsupported_plugin_contract", "请检查插件组件、共享范围及连接认证方式");
    }

    /** 返回文本和文件共有的成员关系。缺省标识只在兼容旧的内嵌配置时使用。 */
    public List<Map<String, Object>> files(DenPluginVO plugin) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (var object : plugin.getConfigObjects()) {
            if (object == null) continue;
            String type = String.valueOf(object.getOrDefault("objectType", object.getOrDefault("type", "custom")));
            String id = String.valueOf(object.getOrDefault("id", "legacy-" + result.size()));
            var config = new LinkedHashMap<>(object);
            config.put("id", id);
            config.put("objectType", type);
            config.putIfAbsent("title", object.getOrDefault("name", plugin.getName()));
            if (!config.containsKey("latestVersion") && object.get("rawSourceText") instanceof String source) {
                config.put("latestVersion", Map.of("id", id, "rawSourceText", source));
            }
            result.add(Map.of("id", plugin.getId() + ":" + id, "pluginId", plugin.getId(),
                    "configObjectId", id, "configObject", config));
        }
        return result;
    }

    /** 每个插件都走同一条可见性检查，旧详情仍保留根字段。 */
    public Map<String, Object> resolve(DenRequestContext ctx, String id) {
        var value = plugins.resolvePluginById(ctx.getOrganizationId(), id, ctx.getUserId(), ctx.getRole());
        var response = fields(value);
        response.put("items", value instanceof DenPluginVO plugin ? files(plugin) : List.of());
        return response;
    }

    /** 批量结果只覆盖请求中的 ID，部分拒绝不返回名称、正文或成员信息。 */
    public Map<String, Object> batch(DenRequestContext ctx, List<String> ids) {
        if (ids.isEmpty() || ids.size() > 100) throw DenApiException.badRequest("invalid_plugin_ids", "请提供 1 至 100 个插件 ID");
        Map<String, Object> found = new LinkedHashMap<>();
        Map<String, Object> failures = new LinkedHashMap<>();
        for (String id : ids.stream().distinct().toList()) {
            try {
                found.put(id, resolve(ctx, id));
            } catch (DenApiException ex) {
                if (ex.getHttpStatus() != 403 && ex.getHttpStatus() != 404) throw ex;
                failures.put(id, Map.of("status", ex.getHttpStatus(), "error", ex.getCode(), "message", ex.getMessage()));
            }
        }
        return Map.of("plugins", found, "failures", failures);
    }

    /** 返回可管理的成员授权。旧版角色授权保留在 grants，不能被员工端误撤销。 */
    public List<Map<String, Object>> access(DenPluginVO plugin, Map<String, String> memberIds) {
        var result = new ArrayList<Map<String, Object>>();
        if ("org_all".equals(plugin.getAccessMode())) result.add(wide(plugin.getId()));
        for (var grant : plugin.getAccessGrants()) {
            var membership = memberIds.get(grant.getSubjectId());
            if ("user".equals(grant.getSubjectType()) && membership != null) result.add(person(grant, membership));
        }
        return result;
    }

    /** 仅管理员的 includeAccess 投影需要读取本组织成员 ID。 */
    public Map<String, String> members(String org) {
        return organizations.listOrganizationMembers(org).stream().filter(m -> "active".equals(m.status()))
                .collect(Collectors.toMap(DenOrganizationFacade.MemberDetail::userId,
                        DenOrganizationFacade.MemberDetail::memberId));
    }

    /** 老协议保留主体 ID，新协议只接受当前组织的有效成员 ID 或显式的全员查看。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> grant(DenRequestContext ctx, String plugin, JsonNode body) {
        String org = ctx.getOrganizationId();
        var form = new DenPluginAccessGrantForm();
        if (body.has("subjectType") || body.has("subjectId")) {
            if (body.has("orgWide") || body.has("orgMembershipId") || body.has("teamId") || body.has("role")) throw unsupported();
            form.setSubjectType(body.path("subjectType").textValue());
            form.setSubjectId(body.path("subjectId").textValue());
            return withItem(plugins.grantAccess(org, plugin, form, ctx.getUserId()));
        }
        if (!"viewer".equals(body.path("role").asText()) || body.has("teamId")) throw unsupported();
        if (body.has("orgWide")) {
            if (body.has("orgMembershipId") || !body.get("orgWide").isBoolean() || !body.get("orgWide").booleanValue()) {
                throw unsupported();
            }
            plugins.setOrgWide(org, plugin, true, ctx.getUserId());
            return withItem(wide(plugin));
        }
        String membership = body.path("orgMembershipId").asText("");
        String user = members(org).entrySet().stream().filter(e -> e.getValue().equals(membership))
                .map(Map.Entry::getKey).findFirst().orElseThrow(() -> DenApiException.notFound("组织成员不存在"));
        form.setSubjectType("user");
        form.setSubjectId(user);
        return withItem(person(plugins.grantAccess(org, plugin, form, ctx.getUserId()), membership));
    }

    /** 全员访问是插件自身的访问策略，没有单独的授权表行。 */
    private Map<String, Object> wide(String plugin) {
        return Map.of("id", "org_all_" + plugin, "orgWide", true, "role", "viewer");
    }

    /** 员工端授权使用成员 ID，保留旧版的授权主键用于撤回。 */
    private Map<String, Object> person(DenPluginAccessVO grant, String membership) {
        return Map.of("id", grant.getId(), "orgMembershipId", membership, "role", "viewer");
    }

    /** 同时提供旧版平铺字段和当前客户端的 item。 */
    private Map<String, Object> withItem(Object value) {
        var response = fields(value);
        response.put("item", value);
        return response;
    }

    /** 将已脱敏的返回对象转成可增补兼容字段的映射。 */
    public Map<String, Object> fields(Object value) {
        return json.convertValue(value, new TypeReference<LinkedHashMap<String, Object>>() {});
    }
}
