package com.haoz.openwork.den.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenKnowledgeFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenSessionFacade;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.resource.dao.DenResourceReceiptDao;
import com.haoz.openwork.den.module.resource.domain.entity.DenResourceReceiptEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 登录终端回执只说明终端上报的应用状态，不作为下一次读取的授权凭证。
 *
 * @author haoz
 * @date 2026-12-20
 */
@Service
@RequiredArgsConstructor
public class DenResourceReceiptService {
    private static final Set<String> FIELDS = Set.of("revision", "state", "reasonCode", "clientVersion");
    private static final Set<String> ERRORS = Set.of("apply_failed", "invalid_snapshot", "sync_failed");
    private static final List<String> PRIORITY = List.of("incompatible", "failed", "offline", "pending", "applied");
    private final DenResourceReceiptDao receipts;
    private final DenSessionFacade sessions;
    private final DenOrganizationFacade organizations;
    private final DenKnowledgeFacade knowledge;
    private final DenManagedResourceService resources;
    private final WorkResourceService work;
    private final DenAuditLogService audit;

    @Value("${openwork.managed-work.offline-after-minutes:15}")
    private int offlineAfterMinutes;

    /** 只接受已协商协议的当前登录身份，禁止代报及写入任意错误正文。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, String> acknowledge(DenRequestContext ctx, String contract, Map<String, Object> body) {
        if (!DenManagedResourceService.CONTRACT.equals(contract)) {
            throw DenApiException.conflict("unsupported_contract", "请升级客户端后重新同步");
        }
        if (!FIELDS.containsAll(body.keySet()) || !(body.get("revision") instanceof String revision)
                || !(body.get("state") instanceof String state) || !(body.get("clientVersion") instanceof String version)
                || version.length() > 48 || !version.matches("[0-9]+(\\.[0-9]+){1,3}([-+][0-9A-Za-z.-]+)?")
                || !validResult(state, body.get("reasonCode"))) {
            throw DenApiException.badRequest("invalid_receipt", "请核对版本和回执结果");
        }
        sessions.lockSession(ctx);
        var snapshot = resources.getResourceSnapshot(ctx.getOrganizationId(), ctx.getUserId());
        if (!revision.equals(snapshot.getRevision()) || !snapshot.getOrgMemberId().equals(ctx.getOrgMemberId())) {
            throw DenApiException.conflict("stale_inventory", "清单已变化，请重新同步");
        }
        var row = receipts.selectOne(new LambdaQueryWrapper<DenResourceReceiptEntity>()
                .eq(DenResourceReceiptEntity::getOrganizationId, ctx.getOrganizationId())
                .eq(DenResourceReceiptEntity::getMemberId, ctx.getOrgMemberId())
                .eq(DenResourceReceiptEntity::getClientSessionId, ctx.getSessionId()));
        String reason = (String) body.get("reasonCode");
        boolean insert = row == null;
        if (insert) {
            row = new DenResourceReceiptEntity();
            row.setId(UlidGenerator.nextId("rrc"));
            row.setOrganizationId(ctx.getOrganizationId());
            row.setMemberId(ctx.getOrgMemberId());
            row.setClientSessionId(ctx.getSessionId());
            row.setCreateUserId(ctx.getUserId());
        } else if (revision.equals(row.getInventoryRevision()) && ("applied".equals(row.getState())
                || (state.equals(row.getState()) && Objects.equals(reason, row.getReasonCode())
                    && version.equals(row.getClientVersion())))) {
            return confirmation(row);
        }
        row.setInventoryRevision(revision);
        row.setState(state);
        row.setReasonCode(reason);
        row.setClientVersion(version);
        row.setUpdateUserId(ctx.getUserId());
        row.setConfirmedAt(OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS));
        row.setUpdateTime(row.getConfirmedAt());
        if ((insert ? receipts.insert(row) : receipts.updateById(row)) != 1) {
            throw DenApiException.conflict("receipt_conflict", "请重新同步");
        }
        audit.record(ctx.getOrganizationId(), ctx.getUserId(), "resources.ack", "resource_receipt", row.getId(),
                Map.of("revision", revision, "state", state, "reasonCode", Objects.toString(reason, ""),
                        "requestId", UlidGenerator.nextId("req")));
        return confirmation(row);
    }

    /** 状态和原因配对校验，成功不能夹带错误。 */
    private boolean validResult(String state, Object reason) {
        return switch (state) {
            case "applied" -> reason == null;
            case "failed" -> reason == null || reason instanceof String text && ERRORS.contains(text);
            case "incompatible" -> reason == null || "unsupported_contract".equals(reason);
            default -> false;
        };
    }

    /** 重复上报返回相同确认时间。 */
    private Map<String, String> confirmation(DenResourceReceiptEntity receipt) {
        return Map.of("revision", receipt.getInventoryRevision(), "confirmedAt", receipt.getConfirmedAt().toInstant().toString());
    }

    /** 当前登录终端的脱敏状态，旧摘要不能推断成具体的旧库版本。 */
    public record Terminal(int number, String state, boolean confirmed, String reasonCode, String clientVersion,
                           String confirmedAt, String lastSeenAt) {}

    /** 层次固定为成员、授权来源、终端，不泄露登录会话标识。 */
    public record Member(String memberId, String userId, String displayName, String role, boolean authorized,
                         List<String> sources, String state, List<Terminal> terminals) {}

    /** 成员计数和终端计数分别按分页前的实际授权范围计算。 */
    public record Access(String revision, int total, int targetMembers, int appliedMembers, int targetSessions,
                         int appliedSessions, List<Member> items) {}

    /** 同一数据库视图内批量关联当前成员、授权、活跃会话和各自应收的快照。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Access effectiveAccess(String org, String kind, String id, String userId, int page, int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw DenApiException.badRequest("invalid_page", "请检查知识库和分页范围");
        }
        String revision;
        if ("kb".equals(kind)) {
            try {
                revision = knowledge.revision(org, Long.parseLong(id));
            } catch (NumberFormatException invalid) {
                throw DenApiException.badRequest("invalid_resource","请检查知识库标识");
            }
        } else {
            var row = work.get(org,id);
            if (!WorkResourceService.TYPES.contains(kind) || !kind.equals(row.getResourceType())) {
                throw DenApiException.notFound("资源不可用");
            }
            revision = row.getRevision().toString();
        }
        var members = organizations.listOrganizationMembers(org).stream()
                .filter(m -> "active".equals(m.status()) && (userId == null || userId.equals(m.userId())))
                .sorted(Comparator.comparing(DenOrganizationFacade.MemberDetail::memberId)).toList();
        var inventories = resources.snapshots(org, members);
        var logins = sessions.activeLogins(org).stream().collect(Collectors.groupingBy(DenSessionFacade.Login::userId));
        var received = receipts.selectList(new LambdaQueryWrapper<DenResourceReceiptEntity>()
                        .eq(DenResourceReceiptEntity::getOrganizationId, org))
                .stream().collect(Collectors.groupingBy(DenResourceReceiptEntity::getMemberId,
                        Collectors.toMap(DenResourceReceiptEntity::getClientSessionId, r -> r)));
        var threshold = Instant.now().minus(Math.max(1, offlineAfterMinutes), ChronoUnit.MINUTES);
        int targetMembers = 0, appliedMembers = 0, targetSessions = 0, appliedSessions = 0;
        List<Member> items = new ArrayList<>();
        long offset = (long) (page - 1) * size;
        for (int i = 0; i < members.size(); i++) {
            var m = members.get(i);
            var inventory = inventories.get(m.memberId());
            var sources = "kb".equals(kind) ? inventory.grants().stream().filter(g -> g.id().equals(id))
                    .findFirst().map(DenKnowledgeFacade.Grant::sources).orElse(List.of())
                    : inventory.resourceSources().getOrDefault(id,List.of());
            var byLogin = received.getOrDefault(m.memberId(), Map.of());
            List<Terminal> terminals = new ArrayList<>();
            for (var login : logins.getOrDefault(m.userId(), List.of())) {
                var ack = byLogin.get(login.id());
                boolean current = ack != null && inventory.snapshot().getRevision().equals(ack.getInventoryRevision());
                String state = login.lastSeenAt().isBefore(threshold) ? "offline" : current ? ack.getState() : "pending";
                terminals.add(new Terminal(terminals.size() + 1, state, "applied".equals(state),
                        current ? ack.getReasonCode() : null, ack == null ? null : ack.getClientVersion(),
                        ack == null ? null : ack.getConfirmedAt().toInstant().toString(), login.lastSeenAt().toString()));
            }
            String state = terminals.stream().map(Terminal::state).min(Comparator.comparingInt(PRIORITY::indexOf))
                    .orElse("not_logged_in");
            if (!sources.isEmpty()) {
                targetMembers++;
                if ("applied".equals(state)) {
                    appliedMembers++;
                }
                targetSessions += terminals.size();
                appliedSessions += (int) terminals.stream().filter(Terminal::confirmed).count();
            }
            if (i >= offset && i < offset + size) {
                items.add(new Member(m.memberId(), m.userId(), m.displayName(), m.role(), !sources.isEmpty(),
                        sources, state, terminals));
            }
        }
        return new Access(revision, members.size(), targetMembers, appliedMembers, targetSessions, appliedSessions, items);
    }
}
