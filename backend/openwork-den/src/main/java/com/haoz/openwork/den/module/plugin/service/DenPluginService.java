package com.haoz.openwork.den.module.plugin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.plugin.dao.DenMarketplaceDao;
import com.haoz.openwork.den.module.plugin.dao.DenPluginAccessDao;
import com.haoz.openwork.den.module.plugin.dao.DenPluginDao;
import com.haoz.openwork.den.module.plugin.domain.entity.DenMarketplaceEntity;
import com.haoz.openwork.den.module.plugin.domain.entity.DenPluginAccessEntity;
import com.haoz.openwork.den.module.plugin.domain.entity.DenPluginEntity;
import com.haoz.openwork.den.module.plugin.domain.form.DenMarketplaceSaveForm;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginAccessGrantForm;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginSaveForm;
import com.haoz.openwork.den.module.plugin.domain.vo.DenMarketplaceVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginAccessVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginVO;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 企业受管插件、细粒度授权与内部插件市场核心服务。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenPluginService {

    private static final Set<String> VALID_ACCESS_MODES = Set.of("org_all", "restricted");
    private static final Set<String> VALID_SUBJECT_TYPES = Set.of("user", "role");

    private final DenPluginDao pluginDao;
    private final DenPluginAccessDao accessDao;
    private final DenMarketplaceDao marketplaceDao;
    private final DenManagedResourceService legacyResourceService;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 查询组织插件列表（普通成员仅看到 org_all 或被授权的 active 插件；管理员可看全部）。
     */
    public List<DenPluginVO> listPlugins(
            String orgId, String userId, String role, String status, boolean includeAccess, boolean adminView) {
        LambdaQueryWrapper<DenPluginEntity> wrapper = new LambdaQueryWrapper<DenPluginEntity>()
                .eq(DenPluginEntity::getOrganizationId, orgId)
                .orderByDesc(DenPluginEntity::getUpdateTime);
        if (!adminView && StringUtils.isNotBlank(status) && !"active".equalsIgnoreCase(status.trim())) {
            return List.of();
        }
        if (StringUtils.isNotBlank(status)) {
            wrapper.eq(DenPluginEntity::getStatus, status.trim().toLowerCase(Locale.ROOT));
        } else if (!adminView) {
            wrapper.eq(DenPluginEntity::getStatus, "active");
        }
        List<DenPluginEntity> all = pluginDao.selectList(wrapper);
        return all.stream()
                .filter(p -> adminView || canUserAccessPlugin(p, userId, role))
                .map(p -> toPluginVO(p, includeAccess))
                .toList();
    }

    /**
     * 新增或按 slug 更新企业插件。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenPluginVO savePlugin(String orgId, DenPluginSaveForm form, String actorId) {
        if (form != null && form.isUnsupportedContract()) {
            throw DenApiException.badRequest("unsupported_plugin_contract", "当前服务不支持此插件组件或共享方式，未保存插件");
        }
        if (form == null || StringUtils.isBlank(form.getName())) {
            throw DenApiException.badRequest("invalid_plugin", "请填写插件名称");
        }
        String slug = StringUtils.isNotBlank(form.getSlug())
                ? form.getSlug().trim().toLowerCase(Locale.ROOT)
                : form.getName().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        String accessMode = StringUtils.isBlank(form.getAccessMode())
                ? "org_all" : form.getAccessMode().trim().toLowerCase(Locale.ROOT);
        if (!VALID_ACCESS_MODES.contains(accessMode)) {
            throw DenApiException.badRequest("invalid_access_mode", "访问策略仅支持 org_all 或 restricted");
        }

        DenPluginEntity existing = pluginDao.selectOne(new LambdaQueryWrapper<DenPluginEntity>()
                .eq(DenPluginEntity::getOrganizationId, orgId)
                .eq(DenPluginEntity::getSlug, slug));
        DenPluginEntity entity = existing != null ? existing : new DenPluginEntity();
        if (existing == null) {
            entity.setId(UlidGenerator.nextId("plg"));
            entity.setOrganizationId(orgId);
            entity.setSlug(slug);
            entity.setStatus("active");
        }
        entity.setMarketplaceId(StringUtils.trimToNull(form.getMarketplaceId()));
        entity.setName(form.getName().trim());
        entity.setDescription(form.getDescription() != null ? form.getDescription().trim() : "");
        entity.setVersion(StringUtils.isNotBlank(form.getVersion()) ? form.getVersion().trim() : "1.0.0");
        entity.setManifestJson(toJson(form.getManifest() != null ? form.getManifest() : Map.of()));
        entity.setConfigObjectsJson(toJson(form.getConfigObjects() != null ? form.getConfigObjects() : List.of()));
        entity.setMcpConnectionIdsJson(toJson(form.getMcpConnectionIds() != null ? form.getMcpConnectionIds() : List.of()));
        entity.setAccessMode(accessMode);

        if (existing == null) {
            pluginDao.insert(entity);
        } else {
            pluginDao.updateById(entity);
        }
        auditLogService.record(orgId, actorId, "plugin.save", "plugin", entity.getId(),
                Map.of("slug", slug, "accessMode", accessMode));
        return toPluginVO(entity, true);
    }

    /**
     * 归档或恢复插件。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenPluginVO updatePluginStatus(String orgId, String pluginId, String status, String actorId) {
        DenPluginEntity entity = requirePlugin(orgId, pluginId);
        entity.setStatus(status);
        entity.setUpdateTime(LocalDateTime.now());
        pluginDao.updateById(entity);
        auditLogService.record(orgId, actorId, "plugin." + status, "plugin", pluginId, Map.of("slug", entity.getSlug()));
        return toPluginVO(entity, false);
    }

    /**
     * 更新插件的配置对象列表或绑定 MCP 连接列表。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenPluginVO updatePluginConfigOrMcp(
            String orgId, String pluginId, List<Map<String, Object>> configObjects, List<String> mcpIds, String actorId) {
        DenPluginEntity entity = requirePlugin(orgId, pluginId);
        if (configObjects != null) {
            entity.setConfigObjectsJson(toJson(configObjects));
        }
        if (mcpIds != null) {
            entity.setMcpConnectionIdsJson(toJson(mcpIds));
        }
        entity.setUpdateTime(LocalDateTime.now());
        pluginDao.updateById(entity);
        auditLogService.record(orgId, actorId, "plugin.update_binding", "plugin", pluginId, Map.of("slug", entity.getSlug()));
        return toPluginVO(entity, false);
    }

    /**
     * 查询插件的授权记录列表。
     */
    public List<DenPluginAccessVO> listAccessGrants(String orgId, String pluginId) {
        requirePlugin(orgId, pluginId);
        return accessDao.selectList(new LambdaQueryWrapper<DenPluginAccessEntity>()
                        .eq(DenPluginAccessEntity::getOrganizationId, orgId)
                        .eq(DenPluginAccessEntity::getPluginId, pluginId))
                .stream()
                .map(this::toAccessVO)
                .toList();
    }

    /**
     * 为插件添加成员或角色授权记录（幂等）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenPluginAccessVO grantAccess(String orgId, String pluginId, DenPluginAccessGrantForm form, String actorId) {
        if (pluginDao.lockPlugin(orgId, pluginId) == null) throw DenApiException.notFound("插件不存在");
        if (form == null || StringUtils.isBlank(form.getSubjectType()) || StringUtils.isBlank(form.getSubjectId())) {
            throw DenApiException.badRequest("invalid_grant", "请填写授权主体类型与主体标识");
        }
        String subjectType = form.getSubjectType().trim().toLowerCase(Locale.ROOT);
        if (!VALID_SUBJECT_TYPES.contains(subjectType)) {
            throw DenApiException.badRequest("invalid_subject_type", "主体类型仅支持 user 或 role");
        }
        String subjectId = form.getSubjectId().trim();
        DenPluginAccessEntity existing = accessDao.selectOne(new LambdaQueryWrapper<DenPluginAccessEntity>()
                .eq(DenPluginAccessEntity::getOrganizationId, orgId)
                .eq(DenPluginAccessEntity::getPluginId, pluginId)
                .eq(DenPluginAccessEntity::getSubjectType, subjectType)
                .eq(DenPluginAccessEntity::getSubjectId, subjectId));
        if (existing != null) {
            return toAccessVO(existing);
        }
        DenPluginAccessEntity grant = new DenPluginAccessEntity();
        grant.setId(UlidGenerator.nextId("pga"));
        grant.setOrganizationId(orgId);
        grant.setPluginId(pluginId);
        grant.setSubjectType(subjectType);
        grant.setSubjectId(subjectId);
        grant.setGrantedBy(actorId);
        accessDao.insert(grant);
        auditLogService.record(orgId, actorId, "plugin.grant_access", "plugin", pluginId,
                Map.of("subjectType", subjectType, "subjectId", subjectId));
        return toAccessVO(grant);
    }

    /**
     * 撤销插件的指定授权记录。
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeAccess(String orgId, String pluginId, String grantId, String actorId) {
        requirePlugin(orgId, pluginId);
        int deleted = accessDao.delete(new LambdaQueryWrapper<DenPluginAccessEntity>()
                .eq(DenPluginAccessEntity::getId, grantId)
                .eq(DenPluginAccessEntity::getOrganizationId, orgId)
                .eq(DenPluginAccessEntity::getPluginId, pluginId));
        if (deleted == 0) {
            throw DenApiException.notFound("授权记录不存在");
        }
        auditLogService.record(orgId, actorId, "plugin.revoke_access", "plugin", pluginId, Map.of("grantId", grantId));
    }

    /**
     * 解析单个插件详情（优先查 den_plugin，未命中时向后兼容 den_managed_resource）。
     */
    public Object resolvePluginById(String orgId, String pluginId, String userId, String role) {
        DenPluginEntity plugin = pluginDao.selectOne(new LambdaQueryWrapper<DenPluginEntity>()
                .eq(DenPluginEntity::getId, pluginId)
                .eq(DenPluginEntity::getOrganizationId, orgId)
                .eq(DenPluginEntity::getStatus, "active"));
        if (plugin != null) {
            if (!canUserAccessPlugin(plugin, userId, role)) {
                throw DenApiException.forbidden("您暂无该插件的使用权限");
            }
            return toPluginVO(plugin, false);
        }
        return legacyResourceService.getResolvedPlugin(orgId, pluginId);
    }

    /**
     * 保存或更新企业内部插件市场。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenMarketplaceVO saveMarketplace(String orgId, DenMarketplaceSaveForm form, String actorId) {
        if (form == null || StringUtils.isBlank(form.getName())) {
            throw DenApiException.badRequest("invalid_marketplace", "请填写市场名称");
        }
        String slug = StringUtils.isNotBlank(form.getSlug())
                ? form.getSlug().trim().toLowerCase(Locale.ROOT)
                : form.getName().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        DenMarketplaceEntity existing = marketplaceDao.selectOne(new LambdaQueryWrapper<DenMarketplaceEntity>()
                .eq(DenMarketplaceEntity::getOrganizationId, orgId)
                .eq(DenMarketplaceEntity::getSlug, slug));
        DenMarketplaceEntity entity = existing != null ? existing : new DenMarketplaceEntity();
        if (existing == null) {
            entity.setId(UlidGenerator.nextId("mkt"));
            entity.setOrganizationId(orgId);
            entity.setSlug(slug);
        }
        entity.setName(form.getName().trim());
        entity.setDescription(form.getDescription() != null ? form.getDescription().trim() : "");
        entity.setStatus(StringUtils.isNotBlank(form.getStatus()) ? form.getStatus().trim().toLowerCase(Locale.ROOT) : "active");
        if (existing == null) {
            marketplaceDao.insert(entity);
        } else {
            marketplaceDao.updateById(entity);
        }
        auditLogService.record(orgId, actorId, "marketplace.save", "marketplace", entity.getId(), Map.of("slug", slug));
        return toMarketplaceVO(entity, null);
    }

    /**
     * 查询组织内部插件市场列表。
     */
    public List<DenMarketplaceVO> listMarketplaces(String orgId, String status) {
        LambdaQueryWrapper<DenMarketplaceEntity> wrapper = new LambdaQueryWrapper<DenMarketplaceEntity>()
                .eq(DenMarketplaceEntity::getOrganizationId, orgId)
                .orderByDesc(DenMarketplaceEntity::getUpdateTime);
        if (StringUtils.isNotBlank(status)) {
            wrapper.eq(DenMarketplaceEntity::getStatus, status.trim().toLowerCase(Locale.ROOT));
        }
        return marketplaceDao.selectList(wrapper).stream().map(m -> toMarketplaceVO(m, null)).toList();
    }

    /**
     * 解析指定内部插件市场及该市场下当前成员可见的插件清单。
     */
    public DenMarketplaceVO resolveMarketplace(String orgId, String marketplaceId, String userId, String role) {
        DenMarketplaceEntity market = marketplaceDao.selectOne(new LambdaQueryWrapper<DenMarketplaceEntity>()
                .eq(DenMarketplaceEntity::getId, marketplaceId)
                .eq(DenMarketplaceEntity::getOrganizationId, orgId));
        if (market == null) {
            throw DenApiException.notFound("插件市场不存在");
        }
        List<DenPluginVO> plugins = pluginDao.selectList(new LambdaQueryWrapper<DenPluginEntity>()
                        .eq(DenPluginEntity::getOrganizationId, orgId)
                        .eq(DenPluginEntity::getMarketplaceId, marketplaceId)
                        .eq(DenPluginEntity::getStatus, "active"))
                .stream()
                .filter(p -> canUserAccessPlugin(p, userId, role))
                .map(p -> toPluginVO(p, false))
                .toList();
        return toMarketplaceVO(market, plugins);
    }

    /** 配置 ID 必须唯一命中当前组织内的活动插件，再执行和插件详情相同的权限校验。 */
    public DenPluginVO byComponent(String org, String user, String role, String component, boolean lock) {
        var ids = pluginDao.componentPlugins(org, component, lock);
        if (ids.size() != 1) throw DenApiException.notFound("未找到唯一的配置对象");
        Object resolved = resolvePluginById(org, ids.get(0), user, role);
        if (!(resolved instanceof DenPluginVO plugin)) throw DenApiException.notFound("插件不可用");
        return plugin;
    }

    /** 管理员切换全员范围时只更新访问模式，防止覆盖并发修改的插件内容。 */
    @Transactional(rollbackFor = Exception.class)
    public void setOrgWide(String org, String plugin, boolean enabled, String actor) {
        requirePlugin(org, plugin);
        String mode = enabled ? "org_all" : "restricted";
        int changed = pluginDao.update(null, new LambdaUpdateWrapper<DenPluginEntity>()
                .eq(DenPluginEntity::getOrganizationId, org).eq(DenPluginEntity::getId, plugin)
                .ne(DenPluginEntity::getAccessMode, mode)
                .set(DenPluginEntity::getAccessMode, mode).set(DenPluginEntity::getUpdateTime, LocalDateTime.now()));
        if (changed > 0) {
            auditLogService.record(org, actor, enabled ? "plugin.grant_access" : "plugin.revoke_access",
                    "plugin", plugin, Map.of("accessMode", mode));
        }
    }

    /** 只在核对组织后加载单个插件的管理授权。 */
    public DenPluginVO withAccess(String org, String plugin) {
        return toPluginVO(requirePlugin(org, plugin), true);
    }

    private DenPluginEntity requirePlugin(String orgId, String pluginId) {
        DenPluginEntity entity = pluginDao.selectOne(new LambdaQueryWrapper<DenPluginEntity>()
                .eq(DenPluginEntity::getId, pluginId)
                .eq(DenPluginEntity::getOrganizationId, orgId));
        if (entity == null) {
            throw DenApiException.notFound("插件不存在");
        }
        return entity;
    }

    private boolean canUserAccessPlugin(DenPluginEntity plugin, String userId, String role) {
        if ("owner".equals(role) || "admin".equals(role) || "org_all".equals(plugin.getAccessMode())) {
            return true;
        }
        return accessDao.selectCount(new LambdaQueryWrapper<DenPluginAccessEntity>()
                .eq(DenPluginAccessEntity::getOrganizationId, plugin.getOrganizationId())
                .eq(DenPluginAccessEntity::getPluginId, plugin.getId())
                .and(w -> w.eq(DenPluginAccessEntity::getSubjectType, "user").eq(DenPluginAccessEntity::getSubjectId, userId)
                        .or()
                        .eq(DenPluginAccessEntity::getSubjectType, "role").eq(DenPluginAccessEntity::getSubjectId, role))) > 0;
    }

    private DenPluginVO toPluginVO(DenPluginEntity e, boolean includeAccess) {
        List<DenPluginAccessVO> grants = includeAccess
                ? accessDao.selectList(new LambdaQueryWrapper<DenPluginAccessEntity>()
                        .eq(DenPluginAccessEntity::getOrganizationId, e.getOrganizationId())
                        .eq(DenPluginAccessEntity::getPluginId, e.getId())).stream().map(this::toAccessVO).toList()
                : null;
        return DenPluginVO.builder()
                .id(e.getId())
                .organizationId(e.getOrganizationId())
                .marketplaceId(e.getMarketplaceId())
                .slug(e.getSlug())
                .name(e.getName())
                .description(e.getDescription())
                .version(e.getVersion())
                .manifest(parseMap(e.getManifestJson()))
                .configObjects(parseListOfMap(e.getConfigObjectsJson()))
                .mcpConnectionIds(parseStringList(e.getMcpConnectionIdsJson()))
                .accessMode(e.getAccessMode())
                .status(e.getStatus())
                .accessGrants(grants)
                .updateTime(e.getUpdateTime())
                .build();
    }

    private DenPluginAccessVO toAccessVO(DenPluginAccessEntity e) {
        return DenPluginAccessVO.builder()
                .id(e.getId())
                .pluginId(e.getPluginId())
                .subjectType(e.getSubjectType())
                .subjectId(e.getSubjectId())
                .grantedBy(e.getGrantedBy())
                .createTime(e.getCreateTime())
                .build();
    }

    private DenMarketplaceVO toMarketplaceVO(DenMarketplaceEntity e, List<DenPluginVO> plugins) {
        return DenMarketplaceVO.builder()
                .id(e.getId())
                .organizationId(e.getOrganizationId())
                .slug(e.getSlug())
                .name(e.getName())
                .description(e.getDescription())
                .status(e.getStatus())
                .plugins(plugins)
                .updateTime(e.getUpdateTime())
                .build();
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON 序列化失败", ex);
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (StringUtils.isBlank(json)) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private List<Map<String, Object>> parseListOfMap(String json) {
        if (StringUtils.isBlank(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private List<String> parseStringList(String json) {
        if (StringUtils.isBlank(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }
}
