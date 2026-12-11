package com.haoz.openwork.gateway.module.access.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.access.dao.GwModelAccessDao;
import com.haoz.openwork.gateway.module.access.domain.entity.GwModelAccessEntity;
import com.haoz.openwork.gateway.module.access.domain.form.GwModelAccessRuleForm;
import com.haoz.openwork.gateway.module.access.domain.vo.GwModelAccessVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 模型细粒度可见与调用权限服务：未配置规则时默认对全组织开放；配置规则后按 user > role > org_all 优先级判定。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class GwModelAccessService {

    private static final Set<String> ALLOWED_SUBJECT_TYPES = Set.of("org_all", "role", "user");

    private final GwModelAccessDao accessDao;

    /**
     * 覆盖保存指定模型的访问权限规则列表（传入空列表代表恢复默认全组织开放）。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<GwModelAccessVO> replaceRules(String organizationId, String modelId, List<GwModelAccessRuleForm> rules) {
        if (!StringUtils.hasText(organizationId) || !StringUtils.hasText(modelId)) {
            throw DenApiException.badRequest("invalid_args", "组织 ID 与模型 ID 不能为空");
        }
        accessDao.delete(new LambdaQueryWrapper<GwModelAccessEntity>()
                .eq(GwModelAccessEntity::getOrganizationId, organizationId)
                .eq(GwModelAccessEntity::getModelId, modelId));

        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now();
        for (GwModelAccessRuleForm rule : rules) {
            if (rule == null || !StringUtils.hasText(rule.getSubjectType())) {
                continue;
            }
            String subjectType = rule.getSubjectType().trim().toLowerCase(Locale.ROOT);
            if (!ALLOWED_SUBJECT_TYPES.contains(subjectType)) {
                throw DenApiException.badRequest("invalid_subject_type", "不支持的主体类型: " + rule.getSubjectType());
            }
            String subjectId = "org_all".equals(subjectType) ? "" : (rule.getSubjectId() != null ? rule.getSubjectId().trim() : "");
            if (!"org_all".equals(subjectType) && !StringUtils.hasText(subjectId)) {
                throw DenApiException.badRequest("subject_id_required", "按角色或成员授权时必须填写主体标识");
            }
            GwModelAccessEntity entity = new GwModelAccessEntity();
            entity.setId(UlidGenerator.nextId("gma_"));
            entity.setOrganizationId(organizationId);
            entity.setModelId(modelId);
            entity.setSubjectType(subjectType);
            entity.setSubjectId(subjectId);
            entity.setAllowFlag(rule.getAllowFlag() == null || rule.getAllowFlag());
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            accessDao.insert(entity);
        }
        return listRules(organizationId, modelId);
    }

    /**
     * 查询指定模型已配置的全部访问权限规则。
     */
    public List<GwModelAccessVO> listRules(String organizationId, String modelId) {
        return accessDao.selectList(new LambdaQueryWrapper<GwModelAccessEntity>()
                        .eq(GwModelAccessEntity::getOrganizationId, organizationId)
                        .eq(GwModelAccessEntity::getModelId, modelId)
                        .orderByAsc(GwModelAccessEntity::getSubjectType)
                        .orderByAsc(GwModelAccessEntity::getSubjectId))
                .stream()
                .map(e -> GwModelAccessVO.builder()
                        .id(e.getId())
                        .modelId(e.getModelId())
                        .subjectType(e.getSubjectType())
                        .subjectId(e.getSubjectId())
                        .allowFlag(e.getAllowFlag())
                        .build())
                .toList();
    }

    /**
     * 判断指定成员是否对某模型拥有可见与调用权限。
     * 规则优先级：指定成员（user） > 所属角色（role） > 全组织（org_all）。
     */
    public boolean isModelAllowedForMember(String organizationId, String modelId, String userId, String role) {
        List<GwModelAccessEntity> rules = accessDao.selectList(new LambdaQueryWrapper<GwModelAccessEntity>()
                .eq(GwModelAccessEntity::getOrganizationId, organizationId)
                .eq(GwModelAccessEntity::getModelId, modelId));
        if (rules.isEmpty()) {
            return true;
        }
        // 1. 优先匹配显式成员规则
        if (StringUtils.hasText(userId)) {
            for (GwModelAccessEntity r : rules) {
                if ("user".equals(r.getSubjectType()) && userId.equals(r.getSubjectId())) {
                    return Boolean.TRUE.equals(r.getAllowFlag());
                }
            }
        }
        // 2. 其次匹配角色规则
        if (StringUtils.hasText(role)) {
            for (GwModelAccessEntity r : rules) {
                if ("role".equals(r.getSubjectType()) && role.equalsIgnoreCase(r.getSubjectId())) {
                    return Boolean.TRUE.equals(r.getAllowFlag());
                }
            }
        }
        // 3. 再次匹配全组织默认规则
        for (GwModelAccessEntity r : rules) {
            if ("org_all".equals(r.getSubjectType())) {
                return Boolean.TRUE.equals(r.getAllowFlag());
            }
        }
        // 4. 若在纯网关转发路径中未知 Den 角色，且存在允许类角色规则（无 user/org_all 拒绝），放行给角色目录层校验
        if (!StringUtils.hasText(role)) {
            boolean hasAllowRoleRule = rules.stream()
                    .anyMatch(r -> "role".equals(r.getSubjectType()) && Boolean.TRUE.equals(r.getAllowFlag()));
            if (hasAllowRoleRule) {
                return true;
            }
        }
        return false;
    }
}
