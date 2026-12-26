package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.haoz.openwork.den.api.DenAuditFacade;
import com.haoz.openwork.den.api.WorkResourceAccessChanged;
import com.haoz.openwork.den.api.WorkResourceRevoked;
import com.haoz.openwork.den.api.DenOrganizationFacade.AccessChange;
import com.haoz.openwork.den.module.kb.dao.KbAccessDao;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbTurnDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbAccessEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 只在权限变更原事务内运行，保留真正失权的事实，不依赖清单刷新或历史解密。
 * @author haoz
 * @date 2026-12-20
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class KbRevocationService {
    private final KbBaseDao bases;
    private final KbAccessDao access;
    private final KbTurnDao turns;
    private final DenAuditFacade audit;

    /** 历史授权快照保持不变，只延续仍有权的在途操作。 */
    public void retain(String org, Long kb, long revision) {
        turns.retain(org, kb.toString(), revision);
    }

    /** 库级授权只处理明确失去最后一个来源的用户。 */
    public void lost(String org, Long kb, List<String> users, String actor) {
        revoke(org, kb == null ? null : kb.toString(), null, users, actor);
    }

    /** 与资源保存共用事务，已撤回的模板或技能不能因重新授权而恢复旧消息。 */
    @EventListener
    public void resourceLost(WorkResourceRevoked event) {
        revoke(event.org(), null, event.resourceId(), List.copyOf(event.users()), "system");
    }

    /** 纯授权修订沿用当轮正文，复验仍须通过当前用户、角色、组织及资源状态检查。 */
    @EventListener
    public void resourceAccessChanged(WorkResourceAccessChanged event) {
        turns.retainResourceAccess(event.org(), event.resourceId(), event.revision());
    }

    /** 只为实际失效的轮次和其后续引用写入脱敏审计。 */
    private void revoke(String org, String kb, String resource, List<String> users, String actor) {
        if (users != null && users.isEmpty()) return;
        for (var id : turns.revoke(org, kb, resource, users, actor)) {
            audit.record(org, actor, "kb.turn.revoked", "kb_turn", id,
                    Map.of("traceId", id, "result", "revoked", "reason", "access_revoked"));
        }
    }

    /** 角色变更比较有效来源，离职删除个人规则，停用组织使所有历史失效。 */
    @EventListener
    public void changed(AccessChange change) {
        String org = change.organizationId(), user = change.userId();
        if (user == null) {
            lost(org, null, null, "system");
            return;
        }
        var rules = access.selectList(new LambdaQueryWrapper<KbAccessEntity>().eq(KbAccessEntity::getOrganizationId, org))
                .stream().collect(Collectors.groupingBy(KbAccessEntity::getKbId));
        if (change.currentRole() == null) {
            var ids = rules.entrySet().stream().filter(entry -> entry.getValue().stream()
                    .anyMatch(rule -> "member".equals(rule.getSubjectType()) && user.equals(rule.getSubjectId())))
                    .map(Map.Entry::getKey).sorted().toList();
            for (var id : ids) {
                bases.update(null, new LambdaUpdateWrapper<KbBaseEntity>().eq(KbBaseEntity::getOrganizationId, org)
                        .eq(KbBaseEntity::getId, id).setSql("revision=revision+1,update_time=now(),update_user_id='system'"));
                retain(org, id, bases.selectById(id).getRevision());
            }
            access.delete(new LambdaQueryWrapper<KbAccessEntity>().eq(KbAccessEntity::getOrganizationId, org)
                    .eq(KbAccessEntity::getSubjectType, "member").eq(KbAccessEntity::getSubjectId, user));
            lost(org, null, List.of(user), "system");
            return;
        }
        var libraries = bases.selectList(new LambdaQueryWrapper<KbBaseEntity>().eq(KbBaseEntity::getOrganizationId, org)
                .eq(KbBaseEntity::getStatus, "active").apply("deleted_flag=FALSE").orderByAsc(KbBaseEntity::getId));
        for (var kb : libraries) {
            var audience = KbAudience.from(kb.getVisibility(), rules.getOrDefault(kb.getId(), List.of()));
            if (!audience.sources("active", user, change.previousRole()).isEmpty()
                    && audience.sources("active", user, change.currentRole()).isEmpty()) {
                lost(org, kb.getId(), List.of(user), "system");
            }
        }
    }
}
