package com.haoz.openwork.den.module.audit.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenAuditFacade;
import com.haoz.openwork.den.module.audit.dao.DenAuditLogDao;
import com.haoz.openwork.den.module.audit.domain.entity.DenAuditLogEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 企业控制面审计日志记录与查询服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class DenAuditLogService implements DenAuditFacade {

    private final DenAuditLogDao auditLogDao;
    private final ObjectMapper objectMapper;

    /**
     * 记录一条脱敏后的控制面变更审计日志。
     */
    @Override
    public void record(
            String organizationId,
            String actorId,
            String action,
            String targetType,
            String targetId,
            Map<String, Object> summary) {
        DenAuditLogEntity entity = new DenAuditLogEntity();
        entity.setOrganizationId(organizationId);
        entity.setActorId(actorId != null ? actorId : "system");
        entity.setAction(action);
        entity.setTargetType(targetType);
        entity.setTargetId(targetId);
        entity.setSummaryJson(toJson(summary));
        entity.setCreateTime(LocalDateTime.now());
        if (auditLogDao.insert(entity) != 1) {
            throw new IllegalStateException("审计写入失败");
        }
    }

    /**
     * 查询指定组织最近的审计日志。
     */
    public List<DenAuditLogEntity> listRecent(String organizationId, int limit) {
        return auditLogDao.selectList(
                new LambdaQueryWrapper<DenAuditLogEntity>()
                        .eq(DenAuditLogEntity::getOrganizationId, organizationId)
                        .orderByDesc(DenAuditLogEntity::getId)
                        .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }

    /** 审计摘要必须完整落库，不能用空记录掩盖序列化错误。 */
    private String toJson(Map<String, Object> summary) {
        if (summary == null || summary.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("审计摘要格式错误");
        }
    }
}
