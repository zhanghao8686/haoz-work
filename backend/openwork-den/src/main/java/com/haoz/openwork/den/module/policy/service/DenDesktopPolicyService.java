package com.haoz.openwork.den.module.policy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.policy.dao.DenDesktopPolicyDao;
import com.haoz.openwork.den.module.policy.domain.entity.DenDesktopPolicyEntity;
import com.haoz.openwork.den.module.policy.domain.vo.DenDesktopConfigVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组织桌面安全策略版本化发布与客户端同步服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class DenDesktopPolicyService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenDesktopPolicyDao policyDao;
    private final DenOrganizationDao organizationDao;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 发布组织新版本桌面安全策略：旧生效版本自动失活，版本号单调递增，保证同组织唯一生效版本。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenDesktopPolicyEntity publishPolicy(
            String organizationId,
            boolean sandboxOnly,
            boolean allowLocalProviderKeys,
            Map<String, Object> extraPolicyJson,
            String publishUserId) {
        if (organizationDao.selectById(organizationId) == null) {
            throw DenApiException.notFound("组织不存在");
        }
        policyDao.deactivateCurrentActive(organizationId);
        int nextVersion = policyDao.findMaxVersion(organizationId) + 1;

        DenDesktopPolicyEntity entity = new DenDesktopPolicyEntity();
        entity.setId(UlidGenerator.nextId("pol_"));
        entity.setOrganizationId(organizationId);
        entity.setVersion(nextVersion);
        entity.setActiveFlag(true);
        entity.setSandboxOnlyFlag(sandboxOnly);
        entity.setAllowLocalProviderKeysFlag(allowLocalProviderKeys);
        entity.setPolicyJson(serializeJson(extraPolicyJson));
        entity.setPublishUserId(publishUserId);
        entity.setPublishedAt(LocalDateTime.now());
        policyDao.insert(entity);
        auditLogService.record(
                organizationId,
                publishUserId,
                "policy.publish",
                "desktop_policy",
                entity.getId(),
                Map.of("version", entity.getVersion(), "sandboxOnly", sandboxOnly, "allowLocalProviderKeys", allowLocalProviderKeys));
        return entity;
    }

    /**
     * 查询组织当前生效的桌面安全策略，按 MIT 客户端 desktopConfigSchema 契约组装返回强类型 VO。
     */
    public DenDesktopConfigVO getEffectiveDesktopConfig(String organizationId) {
        if (!StringUtils.hasText(organizationId)) {
            throw DenApiException.badRequest("org_required", "当前会话未绑定活跃组织");
        }
        DenDesktopPolicyEntity active = policyDao.selectOne(
                new LambdaQueryWrapper<DenDesktopPolicyEntity>()
                        .eq(DenDesktopPolicyEntity::getOrganizationId, organizationId)
                        .eq(DenDesktopPolicyEntity::getActiveFlag, true));

        Map<String, Object> extra = new LinkedHashMap<>();
        if (active != null && StringUtils.hasText(active.getPolicyJson())) {
            extra.putAll(parseJson(active.getPolicyJson()));
        }

        boolean allowCustomProviders = active == null || Boolean.TRUE.equals(active.getAllowLocalProviderKeysFlag());
        boolean sandboxOnly = active != null && Boolean.TRUE.equals(active.getSandboxOnlyFlag());
        Boolean allowLocalModels = extra.remove("allowLocalModels") instanceof Boolean b ? b : allowCustomProviders;
        extra.remove("allowCustomProviders");
        extra.remove("sandboxOnly");
        extra.remove("cloudAutomationsEnabled");
        extra.remove("connectEnabled");
        extra.remove("version");

        if (sandboxOnly && !extra.containsKey("agentPermissions")) {
            extra.put("agentPermissions", Map.of(
                    "rules", List.of(Map.of(
                            "action", "host_execution",
                            "resource", "*",
                            "effect", "deny",
                            "source", "Organization Policy"
                    ))
            ));
        }
        return DenDesktopConfigVO.builder()
                .version(active != null ? active.getVersion() : 0)
                .sandboxOnly(sandboxOnly)
                .allowCustomProviders(allowCustomProviders)
                .allowLocalModels(allowLocalModels)
                .cloudAutomationsEnabled(false)
                .connectEnabled(true)
                .extraAttributes(extra)
                .build();
    }

    /**
     * 查询组织全部策略版本历史（按版本号降序）。
     */
    public List<DenDesktopPolicyEntity> listVersions(String organizationId) {
        return policyDao.selectList(
                new LambdaQueryWrapper<DenDesktopPolicyEntity>()
                        .eq(DenDesktopPolicyEntity::getOrganizationId, organizationId)
                        .orderByDesc(DenDesktopPolicyEntity::getVersion));
    }

    private String serializeJson(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_policy_json", "策略 JSON 序列化失败");
        }
    }

    private Map<String, Object> parseJson(String raw) {
        try {
            return objectMapper.readValue(raw, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
