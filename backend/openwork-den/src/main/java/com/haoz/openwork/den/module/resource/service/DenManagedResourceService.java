package com.haoz.openwork.den.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade.ManagedWork;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationMemberDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.resource.dao.DenManagedResourceDao;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import com.haoz.openwork.den.module.resource.domain.vo.DenResourceSnapshotVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 组织受管资源（Skills / Plugins / MCP / Prompts）管理与下发服务。
 * 关联凭据强制 AES-256-GCM 密文存储，任何对外响应绝不回显明文或密文。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class DenManagedResourceService {

    private static final Set<String> ALLOWED_TYPES = Set.of("skill", "plugin", "mcp", "prompt");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenManagedResourceDao resourceDao;
    private final DenOrganizationMemberDao memberDao;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final DenOrganizationFacade organizations;

    /**
     * 新增或更新组织受管资源（按 organization_id + resource_type + resource_key 唯一），并记录审计日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenManagedResourceEntity upsertResource(
            String organizationId,
            String resourceType,
            String resourceKey,
            String name,
            String version,
            Map<String, Object> payload,
            String rawSecret,
            Boolean enabled,
            String actorId) {
        String normalizedType = resourceType != null ? resourceType.trim().toLowerCase() : "";
        if (!ALLOWED_TYPES.contains(normalizedType)) {
            throw DenApiException.badRequest("invalid_resource_type", "不支持的受管资源类型: " + resourceType);
        }
        if (!StringUtils.hasText(resourceKey) || !StringUtils.hasText(name)) {
            throw DenApiException.badRequest("invalid_resource", "资源标识和名称不能为空");
        }

        DenManagedResourceEntity existing = resourceDao.selectOne(
                new LambdaQueryWrapper<DenManagedResourceEntity>()
                        .eq(DenManagedResourceEntity::getOrganizationId, organizationId)
                        .eq(DenManagedResourceEntity::getResourceType, normalizedType)
                        .eq(DenManagedResourceEntity::getResourceKey, resourceKey.trim()));

        boolean isCreate = existing == null;
        DenManagedResourceEntity entity = isCreate ? new DenManagedResourceEntity() : existing;
        if (isCreate) {
            entity.setId(UlidGenerator.nextId("res_"));
            entity.setOrganizationId(organizationId);
            entity.setResourceType(normalizedType);
            entity.setResourceKey(resourceKey.trim());
            entity.setCreateTime(LocalDateTime.now());
        }
        entity.setName(name.trim());
        entity.setVersion(StringUtils.hasText(version) ? version.trim() : "1.0.0");
        entity.setPayloadJson(toJson(payload));
        if (StringUtils.hasText(rawSecret)) {
            entity.setSecretEnc(cryptoService.encrypt(rawSecret));
        }
        entity.setEnabledFlag(enabled == null || enabled);
        entity.setUpdateTime(LocalDateTime.now());

        if (isCreate) {
            resourceDao.insert(entity);
        } else {
            resourceDao.updateById(entity);
        }

        auditLogService.record(
                organizationId,
                actorId,
                isCreate ? "resource.create" : "resource.update",
                normalizedType,
                entity.getId(),
                Map.of("resourceKey", entity.getResourceKey(), "name", entity.getName(), "enabled", entity.getEnabledFlag()));
        return entity;
    }

    /**
     * 按 MIT 客户端 normalizeDenResourceSnapshot 契约组装组织受管资源快照。
     */
    public DenResourceSnapshotVO getResourceSnapshot(String organizationId, String userId) {
        DenOrganizationMemberEntity member = memberDao.selectOne(
                new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                        .eq(DenOrganizationMemberEntity::getOrganizationId, organizationId)
                        .eq(DenOrganizationMemberEntity::getUserId, userId));
        String orgMemberId = member != null ? member.getId() : userId;

        List<DenManagedResourceEntity> enabledList = organizations.managedWork(organizationId) == ManagedWork.LEGACY
                ? listEnabledByOrg(organizationId, null) : List.of();
        DenResourceSnapshotVO.ResourceGroupsVO groups = DenResourceSnapshotVO.ResourceGroupsVO.builder()
                .llmProviders(Map.of())
                .marketplaces(Map.of())
                .skills(filterAndMap(enabledList, "skill"))
                .plugins(filterAndMap(enabledList, "plugin"))
                .mcps(filterAndMap(enabledList, "mcp"))
                .prompts(filterAndMap(enabledList, "prompt"))
                .build();

        return DenResourceSnapshotVO.builder()
                .organizationId(organizationId)
                .orgMemberId(orgMemberId)
                .teamIds(List.of())
                .resources(groups)
                .items(enabledList.stream().map(this::toSafeView).toList())
                .build();
    }

    /**
     * 解析单个启用中的受管插件（严格校验所属组织，绝不返回明文或密文凭据）。
     */
    public DenManagedResourceVO getResolvedPlugin(String organizationId, String pluginIdOrKey) {
        DenManagedResourceEntity plugin = resourceDao.selectOne(
                new LambdaQueryWrapper<DenManagedResourceEntity>()
                        .eq(DenManagedResourceEntity::getOrganizationId, organizationId)
                        .eq(DenManagedResourceEntity::getResourceType, "plugin")
                        .eq(DenManagedResourceEntity::getEnabledFlag, true)
                        .and(w -> w.eq(DenManagedResourceEntity::getId, pluginIdOrKey)
                                .or().eq(DenManagedResourceEntity::getResourceKey, pluginIdOrKey)));
        if (plugin == null) {
            throw DenApiException.notFound("插件不存在或未启用");
        }
        return toSafeView(plugin);
    }

    /**
     * 查询组织当前启用中的 Prompt 模板列表。
     */
    public List<DenManagedResourceVO> listEnabledPrompts(String organizationId) {
        if (organizations.managedWork(organizationId) != ManagedWork.LEGACY) {
            return List.of();
        }
        return listEnabledByOrg(organizationId, "prompt").stream().map(this::toSafeView).toList();
    }

    /**
     * 查询组织当前启用中的受管资源列表（可按类型过滤）。
     */
    public List<DenManagedResourceEntity> listEnabledByOrg(String organizationId, String resourceType) {
        LambdaQueryWrapper<DenManagedResourceEntity> wrapper = new LambdaQueryWrapper<DenManagedResourceEntity>()
                .eq(DenManagedResourceEntity::getOrganizationId, organizationId)
                .eq(DenManagedResourceEntity::getEnabledFlag, true)
                .orderByAsc(DenManagedResourceEntity::getResourceType)
                .orderByAsc(DenManagedResourceEntity::getResourceKey);
        if (StringUtils.hasText(resourceType)) {
            wrapper.eq(DenManagedResourceEntity::getResourceType, resourceType.trim().toLowerCase());
        }
        return resourceDao.selectList(wrapper);
    }

    /**
     * 将实体转换为安全视图（零明文、零密文字段）。
     */
    public DenManagedResourceVO toSafeView(DenManagedResourceEntity entity) {
        return DenManagedResourceVO.builder()
                .id(entity.getId())
                .organizationId(entity.getOrganizationId())
                .resourceType(entity.getResourceType())
                .resourceKey(entity.getResourceKey())
                .name(entity.getName())
                .version(entity.getVersion())
                .payload(parseJson(entity.getPayloadJson()))
                .hasSecret(StringUtils.hasText(entity.getSecretEnc()))
                .enabled(entity.getEnabledFlag())
                .updatedAt(entity.getUpdateTime())
                .build();
    }

    private List<DenManagedResourceVO> filterAndMap(List<DenManagedResourceEntity> all, String type) {
        return all.stream()
                .filter(e -> type.equals(e.getResourceType()))
                .map(this::toSafeView)
                .toList();
    }

    private String toJson(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_payload", "资源载荷 JSON 非法");
        }
    }

    private Map<String, Object> parseJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(raw, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
