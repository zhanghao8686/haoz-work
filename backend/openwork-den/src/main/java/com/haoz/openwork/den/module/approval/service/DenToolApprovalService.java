package com.haoz.openwork.den.module.approval.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.approval.dao.DenToolApprovalDao;
import com.haoz.openwork.den.module.approval.domain.entity.DenToolApprovalEntity;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalCreateForm;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalDecisionForm;
import com.haoz.openwork.den.module.approval.domain.vo.DenToolApprovalVO;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 高危工具调用集中审批服务。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenToolApprovalService {

    private final DenToolApprovalDao approvalDao;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    /**
     * 查询组织的工具审批列表（普通成员仅看自己发起的；管理员看全组织队列）。
     */
    public List<DenToolApprovalVO> listApprovals(String orgId, String userId, boolean adminView, String status) {
        LambdaQueryWrapper<DenToolApprovalEntity> wrapper = new LambdaQueryWrapper<DenToolApprovalEntity>()
                .eq(DenToolApprovalEntity::getOrganizationId, orgId)
                .orderByDesc(DenToolApprovalEntity::getCreateTime);
        if (!adminView && StringUtils.isNotBlank(userId)) {
            wrapper.eq(DenToolApprovalEntity::getRequesterUserId, userId);
        }
        if (StringUtils.isNotBlank(status)) {
            wrapper.eq(DenToolApprovalEntity::getStatus, status.trim().toLowerCase(Locale.ROOT));
        }
        return approvalDao.selectList(wrapper).stream().map(this::toVO).toList();
    }

    /**
     * 员工发起一条高危工具调用审批申请。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenToolApprovalVO createApproval(String orgId, String requesterUserId, DenToolApprovalCreateForm form) {
        if (form == null || StringUtils.isBlank(form.getToolName())) {
            throw DenApiException.badRequest("invalid_tool_approval", "请填写申请调用的工具名称");
        }
        DenToolApprovalEntity entity = new DenToolApprovalEntity();
        entity.setId(UlidGenerator.nextId("tap"));
        entity.setOrganizationId(orgId);
        entity.setRequesterUserId(requesterUserId);
        entity.setSessionId(StringUtils.trimToNull(form.getSessionId()));
        entity.setToolName(form.getToolName().trim());
        entity.setArgumentsJson(toJson(form.getArguments() != null ? form.getArguments() : Map.of()));
        entity.setReason(form.getReason() != null ? form.getReason().trim() : "");
        entity.setStatus("pending");
        entity.setExpiresAt(LocalDateTime.now().plusHours(24));
        approvalDao.insert(entity);
        return toVO(entity);
    }

    /**
     * 管理员审批高危工具申请（approved / rejected）并写入控制面审计日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenToolApprovalVO decide(String orgId, String approvalId, DenToolApprovalDecisionForm form, String reviewerId) {
        DenToolApprovalEntity entity = approvalDao.selectOne(new LambdaQueryWrapper<DenToolApprovalEntity>()
                .eq(DenToolApprovalEntity::getId, approvalId)
                .eq(DenToolApprovalEntity::getOrganizationId, orgId));
        if (entity == null) {
            throw DenApiException.notFound("工具审批单不存在");
        }
        if (!"pending".equals(entity.getStatus())) {
            throw DenApiException.conflict("approval_already_decided", "该审批单已处理，当前状态：" + entity.getStatus());
        }
        String decision = form != null && StringUtils.isNotBlank(form.getDecision())
                ? form.getDecision().trim().toLowerCase(Locale.ROOT) : "";
        if (!"approved".equals(decision) && !"rejected".equals(decision)) {
            throw DenApiException.badRequest("invalid_decision", "审批结论仅支持 approved 或 rejected");
        }
        entity.setStatus(decision);
        entity.setReviewerUserId(reviewerId);
        entity.setReviewNote(form.getNote() != null ? form.getNote().trim() : "");
        entity.setReviewedAt(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        approvalDao.updateById(entity);

        auditLogService.record(orgId, reviewerId, "tool_approval." + decision, "tool_approval", approvalId,
                Map.of("toolName", entity.getToolName(), "requesterUserId", entity.getRequesterUserId()));
        return toVO(entity);
    }

    private DenToolApprovalVO toVO(DenToolApprovalEntity e) {
        return DenToolApprovalVO.builder()
                .id(e.getId())
                .organizationId(e.getOrganizationId())
                .requesterUserId(e.getRequesterUserId())
                .sessionId(e.getSessionId())
                .toolName(e.getToolName())
                .arguments(parseMap(e.getArgumentsJson()))
                .reason(e.getReason())
                .status(e.getStatus())
                .reviewerUserId(e.getReviewerUserId())
                .reviewNote(e.getReviewNote())
                .reviewedAt(e.getReviewedAt())
                .createTime(e.getCreateTime())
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
}
