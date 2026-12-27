package com.haoz.openwork.den.module.approval.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
    @Transactional(rollbackFor = Exception.class)
    public List<DenToolApprovalVO> listApprovals(String orgId, String userId, boolean adminView, String status) {
        if (!adminView && StringUtils.isBlank(userId)) throw DenApiException.forbidden("缺少申请人身份");
        expireDue(orgId, null, adminView ? null : userId);
        LambdaQueryWrapper<DenToolApprovalEntity> wrapper = new LambdaQueryWrapper<DenToolApprovalEntity>()
                .eq(DenToolApprovalEntity::getOrganizationId, orgId)
                .orderByDesc(DenToolApprovalEntity::getCreateTime);
        if (!adminView) {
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
        if (form.getToolName().trim().length() > 128 || StringUtils.length(form.getSessionId()) > 128
                || StringUtils.length(form.getReason()) > 512) {
            throw DenApiException.badRequest("invalid_tool_approval", "工具名、会话编号或申请原因过长");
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
        return toVO(approvalDao.selectById(entity.getId()));
    }

    /**
     * 管理员审批高危工具申请（approved / rejected）并写入控制面审计日志。
     */
    @Transactional(rollbackFor = Exception.class, noRollbackFor = Expired.class)
    public DenToolApprovalVO decide(String orgId, String approvalId, DenToolApprovalDecisionForm form, String reviewerId) {
        var entity = requireApproval(orgId, approvalId);
        if (StringUtils.isBlank(reviewerId) || reviewerId.equals(entity.getRequesterUserId())) {
            throw DenApiException.forbidden("申请人不能审批自己的工具调用");
        }
        String decision = switch (StringUtils.trimToEmpty(form == null ? null : form.getDecision()).toLowerCase(Locale.ROOT)) {
            case "approved", "allow_once" -> "approved";
            case "rejected", "deny" -> "rejected";
            default -> throw DenApiException.badRequest("invalid_decision", "只支持单次批准或拒绝");
        };
        String note = StringUtils.trimToEmpty(form.getNote());
        if (note.length() > 512) throw DenApiException.badRequest("invalid_note", "审批备注过长");
        if (approvalDao.decidePending(orgId, approvalId, reviewerId, decision, note) != 1) {
            conflict(orgId, approvalId);
        }
        auditLogService.record(orgId, reviewerId, "tool_approval." + decision, "tool_approval", approvalId,
                Map.of("toolName", entity.getToolName(), "requesterUserId", entity.getRequesterUserId()));
        return toVO(approvalDao.selectById(approvalId));
    }

    /** 核销时再次绑定组织、申请人、会话、工具和参数，不能借另一人的审批放行。 */
    @Transactional(rollbackFor = Exception.class, noRollbackFor = Expired.class)
    public DenToolApprovalVO consume(String org, String id, String user, DenToolApprovalCreateForm call) {
        var entity = requireApproval(org, id);
        if (!entity.getRequesterUserId().equals(user)) throw DenApiException.notFound("工具审批单不存在");
        if (call == null || StringUtils.isBlank(call.getToolName())) {
            throw DenApiException.badRequest("invalid_tool_approval", "请提供原工具调用");
        }
        if (approvalDao.consumeOnce(org, id, user, StringUtils.trimToNull(call.getSessionId()), call.getToolName().trim(),
                toJson(call.getArguments() == null ? Map.of() : call.getArguments())) != 1) {
            conflict(org, id);
        }
        auditLogService.record(org, user, "tool_approval.used", "tool_approval", id, Map.of("toolName", entity.getToolName()));
        return toVO(approvalDao.selectById(id));
    }

    /** 无权跨组织摸查审批编号。 */
    private DenToolApprovalEntity requireApproval(String org, String id) {
        var entity = approvalDao.selectOne(new LambdaQueryWrapper<DenToolApprovalEntity>()
                .eq(DenToolApprovalEntity::getId, id).eq(DenToolApprovalEntity::getOrganizationId, org));
        if (entity == null) throw DenApiException.notFound("工具审批单不存在");
        return entity;
    }

    /** 事务内登记实际到期的记录，不把工具参数传到审计日志。 */
    private boolean expireDue(String org, String id, String user) {
        var ids = approvalDao.expire(org, id, user);
        for (String expired : ids) {
            auditLogService.record(org, "system", "tool_approval.expired", "tool_approval", expired, Map.of());
        }
        return !ids.isEmpty();
    }

    /** 到期虽返回冲突，已生效的到期状态和审计仍须提交。 */
    private void conflict(String org, String id) {
        if (expireDue(org, id, null)) throw new Expired();
        throw DenApiException.conflict("tool_approval_decided", "审批已处理或与原申请不匹配");
    }

    private static final class Expired extends DenApiException {
        /** 保留冲突状态供员工端刷新队列。 */
        private Expired() {
            super(409, "tool_approval_decided", "审批已过期");
        }
    }

    /** 返回审批摘要，原始参数仅用于核销校验。 */
    private DenToolApprovalVO toVO(DenToolApprovalEntity e) {
        return DenToolApprovalVO.builder()
                .id(e.getId())
                .organizationId(e.getOrganizationId())
                .requesterUserId(e.getRequesterUserId())
                .sessionId(e.getSessionId())
                .toolName(e.getToolName())
                .reason(e.getReason())
                .status(e.getStatus())
                .reviewerUserId(e.getReviewerUserId())
                .reviewNote(e.getReviewNote())
                .reviewedAt(e.getReviewedAt())
                .createTime(e.getCreateTime())
                .build();
    }

    /** 持久化原调用参数，供数据库按 JSON 语义比对。 */
    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON 序列化失败", ex);
        }
    }
}
