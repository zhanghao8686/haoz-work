package com.haoz.openwork.den.module.audit.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenAuditFacade;
import com.haoz.openwork.den.module.audit.dao.DenAuditLogDao;
import com.haoz.openwork.den.module.audit.domain.entity.DenAuditLogEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.LocalDate;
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
        return search(organizationId, limit, Map.of());
    }

    /** 仅匹配元数据；先过滤再限制条数，不搜索摘要正文。 */
    public List<DenAuditLogEntity> search(String org, int limit, Map<String, String> filter) {
        var query = new LambdaQueryWrapper<DenAuditLogEntity>().eq(DenAuditLogEntity::getOrganizationId, org);
        String turn = filter.get("turnId"), target = filter.get("target"), result = filter.get("result");
        String action = filter.get("action");
        if (turn != null && !turn.isBlank()) query.eq(DenAuditLogEntity::getTargetType, "kb_turn")
                .eq(DenAuditLogEntity::getTargetId, turn.trim());
        if (target != null && !target.isBlank()) query.and(w -> w.eq(DenAuditLogEntity::getTargetId, target.trim())
                .or().eq(DenAuditLogEntity::getTargetType, target.trim()));
        if (action != null && !action.isBlank()) query.like(DenAuditLogEntity::getAction, action.trim());
        if (result != null && !result.isBlank()) query.apply("summary_json->>'result'={0}", result.trim());
        try {
            if (filter.containsKey("from")) query.ge(DenAuditLogEntity::getCreateTime, LocalDate.parse(filter.get("from")).atStartOfDay());
            if (filter.containsKey("to")) query.lt(DenAuditLogEntity::getCreateTime, LocalDate.parse(filter.get("to")).plusDays(1).atStartOfDay());
        } catch (java.time.DateTimeException ex) {
            throw com.haoz.openwork.common.exception.DenApiException.badRequest("invalid_date", "日期格式无效");
        }
        return auditLogDao.selectList(query.orderByDesc(DenAuditLogEntity::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }

    /** 持久层摘要中未声明的字段一律不带到后台，包括历史版本写入的字段。 */
    public String safeSummary(DenAuditLogEntity row) {
        try {
            var data = objectMapper.readTree(row.getSummaryJson());
            var safe = objectMapper.createObjectNode();
            for (var key : List.of("result", "reason", "status", "revision", "version", "visibility", "requestId",
                    "traceId", "kbId", "docNo", "mode", "kind")) {
                var field = data.path(key);
                if (field.isValueNode() && field.asText().matches("[a-zA-Z0-9._:-]{1,100}")) safe.set(key, field);
            }
            return safe.toString();
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException ignored) {
            return "{}";
        }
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
