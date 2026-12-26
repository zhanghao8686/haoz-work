package com.haoz.openwork.den.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade.ManagedWork;
import com.haoz.openwork.den.api.DenOrganizationFacade.MemberDetail;
import com.haoz.openwork.den.api.DenKnowledgeFacade;
import com.haoz.openwork.den.api.DenInventoryFacade;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.resource.dao.DenManagedResourceDao;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import com.haoz.openwork.den.module.resource.domain.vo.DenResourceSnapshotVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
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
public class DenManagedResourceService implements DenInventoryFacade {

    public static final String CONTRACT = "managed-v1";
    private static final Set<String> ALLOWED_TYPES = Set.of("plugin", "mcp");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenManagedResourceDao resourceDao;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final DenOrganizationFacade organizations;
    private final DenKnowledgeFacade knowledge;
    private final DenDesktopPolicyService policies;
    private final WorkResourceService work;

    /**
     * 兼容原有插件和 MCP 配置；提示词和技能须经独立的受管入口（按 organization_id + resource_type + resource_key 唯一），并记录审计日志。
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
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DenResourceSnapshotVO getResourceSnapshot(String organizationId, String userId) {
        return current(organizationId, organizations.requireActiveMembership(organizationId, userId)).snapshot();
    }

    /** 仅在服务端投影本次受管调用需要的身份和授权摘要。 */
    @Override
    @Transactional(readOnly = true)
    public Authorization authorize(String org, String user) {
        var member = organizations.requireActiveMembership(org, user);
        var inventory = current(org, member);
        return new Authorization(member.getId(), member.getJoinedAt().toString(),
                inventory.snapshot().getRevision(), inventory.grants());
    }

    /** 服务端及员工端使用同一修订算法。 */
    private Inventory current(String organizationId, com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity member) {
        var subject = new MemberDetail(member.getId(), member.getUserId(), null, null, member.getRole(), member.getStatus(),
                member.getJoinedAt(), member.getRevokedAt());
        return snapshots(organizationId, List.of(subject)).get(member.getId());
    }

    /** 授权来源供后台解释，和员工可见的清单分离。 */
    record Inventory(DenResourceSnapshotVO snapshot, List<DenKnowledgeFacade.Grant> grants, Map<String,List<String>> resourceSources) {}

    /** 一次读取同组织的共同输入，避免后台逐个成员重复查目录与策略。 */
    Map<String, Inventory> snapshots(String org, List<MemberDetail> members) {
        var features = organizations.resourceFeatures(org);
        var mode = features.mode();
        var published = features.templates() || features.skills() ? work.published(org) : List.<WorkResourceService.Resource>of();
        var policy = policies.getEffectiveDesktopConfig(org);
        List<DenManagedResourceEntity> legacy = mode == ManagedWork.LEGACY ? listEnabledByOrg(org, null) : List.of();
        var legacyItems = legacy.stream().filter(row -> !WorkResourceService.TYPES.contains(row.getResourceType())).map(this::metadata).toList();
        Map<String, List<DenKnowledgeFacade.Grant>> catalogs = mode == ManagedWork.KNOWLEDGE
                ? knowledge.inventory(org, members) : Map.of();
        Map<String, Inventory> result = new LinkedHashMap<>();
        for (var member : members) {
            if (!"active".equals(member.status()) || member.revokedAt() != null) {
                continue;
            }
            var grants = catalogs.getOrDefault(member.memberId(), List.of());
            var sources = new LinkedHashMap<String,List<String>>();
            var items = new java.util.ArrayList<>(legacyItems);
            for (var resource : published) {
                if (!features.allows(resource.row().getResourceType())) continue;
                var matches = resource.access().sources(member.userId(),member.role());
                if (!matches.isEmpty()) {
                    items.add(resource.metadata());
                    sources.put(resource.row().getId(),matches);
                }
            }
            var groups = DenResourceSnapshotVO.ResourceGroupsVO.builder()
                    .llmProviders(Map.of()).marketplaces(Map.of())
                    .knowledgeBases(grants.stream().map(grant -> new DenResourceSnapshotVO.KnowledgeItem(
                            grant.id(), "kb", grant.name(), grant.revision())).toList())
                    .skills(ofType(items, "skill")).plugins(ofType(items, "plugin"))
                    .mcps(ofType(items, "mcp")).prompts(ofType(items, "prompt")).build();
            String revision = digest(List.of(CONTRACT, org, member.memberId(), member.userId(), member.role(),
                    member.joinedAt().toString(), features, policy, groups.getLlmProviders(), groups.getMarketplaces(),
                    items, sources, grants));
            var snapshot = DenResourceSnapshotVO.builder().contract(CONTRACT).revision(revision)
                    .organizationId(org).orgMemberId(member.memberId()).teamIds(List.of())
                    .resources(groups).items(items).build();
            result.put(member.memberId(), new Inventory(snapshot, grants, sources));
        }
        return result;
    }

    /** 对同一结构的有序数据做摘要，不将原始输入、ACL 或异常正文写入日志。 */
    private String digest(List<?> values) {
        try {
            String canonical = objectMapper.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsString(values);
            return "inv_" + TokenHashUtil.sha256Hex(canonical);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new DenApiException(500, "inventory_failed", "无法生成清单，请稍后重试");
        }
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
        var view = metadata(entity);
        view.setPayload(parseJson(entity.getPayloadJson()));
        return view;
    }

    /** 清单只下发索引字段，不解析或转发旧版资源的任意配置。 */
    private DenManagedResourceVO metadata(DenManagedResourceEntity entity) {
        return DenManagedResourceVO.builder()
                .id(entity.getId())
                .organizationId(entity.getOrganizationId())
                .resourceType(entity.getResourceType())
                .resourceKey(entity.getResourceKey())
                .name(entity.getName())
                .version(entity.getVersion())
                .hasSecret(StringUtils.hasText(entity.getSecretEnc()))
                .enabled(entity.getEnabledFlag())
                .updatedAt(entity.getUpdateTime())
                .build();
    }

    /** 分组与平铺复用相同投影。 */
    private List<DenManagedResourceVO> ofType(List<DenManagedResourceVO> all, String type) {
        return all.stream().filter(e -> type.equals(e.getResourceType())).toList();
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
