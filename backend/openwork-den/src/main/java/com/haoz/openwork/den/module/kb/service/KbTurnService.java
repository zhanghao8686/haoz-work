package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenAuditFacade;
import com.haoz.openwork.den.api.DenInventoryFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.kb.dao.KbTurnDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbTurnEntity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

/** 受管轮次的主体、幂等、密文与保留期边界。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbTurnService {
    private final KbTurnDao turns;
    private final DenOrganizationFacade organizations;
    private final DenInventoryFacade inventories;
    private final DenAuditFacade audit;
    private final KbRetrievalService retrieval;
    private final KbTurnRetention retention;
    private final AesGcmCryptoService crypto;
    private final ObjectMapper json;

    public record Owner(String org, String user, String workspace, String conversation) {
        /** 组织、员工来自登录上下文，另外两个字段只用于分区。 */
        public Owner {
            identifier(workspace, 128);
            identifier(conversation, 128);
        }
    }
    public record Submission(String clientMessageId, String question, String inventoryRevision, String parentTurnId,
                             KbScope scope, int topK) {
        /** 严格限制受管输入；不接受客户端给出的历史正文。 */
        public Submission {
            identifier(clientMessageId, 64);
            if (parentTurnId != null) identifier(parentTurnId, 40);
            if (scope == null || question == null || question.isBlank() || question.length() > 6000 || topK < 1 || topK > 20
                    || inventoryRevision == null || !inventoryRevision.matches("inv_[0-9a-f]{64}")) {
                throw DenApiException.badRequest("invalid_scope", "请检查问题、范围和资料版本");
            }
        }

        /** 不允许异常处理间接打印正文。 */
        @Override public String toString() { return "受管知识请求"; }
    }
    public record Receipt(String id, boolean fresh, String state) {}

    /** 不允许路径、空白或超长编号。 */
    private static void identifier(String value, int size) {
        if (value == null || value.length() > size || !value.matches("[A-Za-z0-9_.:-]+")) {
            throw DenApiException.badRequest("invalid_scope", "请检查会话及消息编号");
        }
    }

    /** 不持有网络调用事务；仅在本事务提交以后才允许发送受理事件。 */
    @Transactional(rollbackFor = Exception.class)
    public Receipt accept(Owner owner, Submission input) {
        var auth = authorization(owner);
        var filters = owned(owner, auth.memberId()).eq(KbTurnEntity::getClientMessageId, input.clientMessageId());
        String canonical = encode(input);
        var prior = turns.selectOne(filters);
        if (prior != null) return replay(owner, prior, auth, canonical);
        if (!auth.revision().equals(input.inventoryRevision())) throw changed();
        var scope = retrieval.resolveScope(owner.org(), owner.user(), input.scope(), false);
        String parent = input.parentTurnId();
        if (parent != null) {
            var previous = require(owner, parent, auth);
            if (!"completed".equals(previous.getState()) || !"answered".equals(previous.getOutcome())
                    || !scope.equals(scope(previous))) throw changed();
        }
        var grants = auth.grants().stream().filter(g -> scope.kbIds().contains(Long.parseLong(g.id())))
                .map(g -> Map.of("id", g.id(), "revision", g.revision(), "sources", g.sources())).toList();
        if (grants.size() != scope.kbIds().size()) throw changed();
        var row = new KbTurnEntity();
        row.setId(UlidGenerator.nextId("trn"));
        row.setOrganizationId(owner.org());
        row.setUserId(owner.user());
        row.setMemberId(auth.memberId());
        row.setWorkspaceId(owner.workspace());
        row.setConversationId(owner.conversation());
        row.setClientMessageId(input.clientMessageId());
        row.setParentTurnId(parent);
        row.setRequestDigest(crypto.turnDigest(canonical, null));
        row.setBindingsJson(encode(Map.of("joinedAt", auth.joinedAt(), "scope", scope, "grants", grants,
                "requestId", UlidGenerator.nextId("req"), "inventoryRevision", auth.revision())));
        row.setContentEnc(crypto.encryptTurn(binding(row), encode(Map.of("question", input.question()))));
        row.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusDays(retention.forOrg(owner.org())));
        if (turns.reserve(row) == 0) return replay(owner, turns.selectOne(filters), auth, canonical);
        audit.record(owner.org(), owner.user(), "kb.turn.accepted", "kb_turn", row.getId(),
                Map.of("traceId", row.getId(), "result", "accepted"));
        return new Receipt(row.getId(), true, "accepted");
    }

    /** 对照最初的带密钥摘要，永不重启已受理请求。 */
    private Receipt replay(Owner owner, KbTurnEntity row, DenInventoryFacade.Authorization auth, String canonical) {
        if (row == null) throw changed();
        check(owner, row, auth);
        String digest = crypto.turnDigest(canonical, row.getRequestDigest());
        if (!MessageDigest.isEqual(digest.getBytes(StandardCharsets.UTF_8), row.getRequestDigest().getBytes(StandardCharsets.UTF_8))) {
            throw DenApiException.conflict("idempotency_conflict", "消息编号已用于另一个请求");
        }
        return new Receipt(row.getId(), false, row.getState());
    }

    /** 未开通、没有密钥或无批准的组织都不能访问受管存储。 */
    DenInventoryFacade.Authorization authorization(Owner owner) {
        retention.forOrg(owner.org());
        if (!crypto.turnKeysReady() || organizations.managedWork(owner.org()) != DenOrganizationFacade.ManagedWork.KNOWLEDGE) {
            throw new DenApiException(403, "feature_disabled", "企业知识问答尚未开放");
        }
        return inventories.authorize(owner.org(), owner.user());
    }

    /** 所有本人查询同时限定员工、成员、组织、工作区和工作区会话。 */
    LambdaQueryWrapper<KbTurnEntity> owned(Owner owner, String member) {
        return new LambdaQueryWrapper<KbTurnEntity>()
                .eq(KbTurnEntity::getOrganizationId, owner.org()).eq(KbTurnEntity::getUserId, owner.user())
                .eq(KbTurnEntity::getMemberId, member).eq(KbTurnEntity::getWorkspaceId, owner.workspace())
                .eq(KbTurnEntity::getConversationId, owner.conversation());
    }

    /** 只返回当前仍有访问资格的轮次。 */
    KbTurnEntity require(Owner owner, String id, DenInventoryFacade.Authorization auth) {
        var row = turns.selectOne(owned(owner, auth.memberId()).eq(KbTurnEntity::getId, id));
        if (row == null) throw DenApiException.notFound("消息不可用");
        check(owner, row, auth);
        return row;
    }

    /** 先验重新入职与授权，再解密。库修订发生变化时，在没有精确证据锚点前拒绝旧结果。 */
    void check(Owner owner, KbTurnEntity row, DenInventoryFacade.Authorization auth) {
        if (row.getContentEnc() == null || !row.getExpiresAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
            throw new DenApiException(410, "expired", "消息已过期或删除");
        }
        var meta = object(row.getBindingsJson());
        if (!auth.joinedAt().equals(meta.path("joinedAt").asText()) || meta.has("revokedAt")) {
            throw DenApiException.notFound("消息不可用");
        }
        var scope = scope(row);
        retrieval.resolveScope(owner.org(), owner.user(), scope, false);
        if (meta.path("grants").size() != scope.kbIds().size()) throw changed();
        for (var source : meta.path("grants")) {
            var grant = auth.grants().stream().filter(g -> g.id().equals(source.path("id").asText())).findFirst()
                    .orElseThrow(() -> DenApiException.notFound("消息不可用"));
            if (!grant.revision().equals(source.path("revision").asText())) throw changed();
        }
    }

    /** 仅限服务端使用，响应端点必须明确投影字段。 */
    public ObjectNode content(Owner owner, String id) {
        return decrypt(require(owner, id, authorization(owner)));
    }

    /** 只有获得数据库执行权的请求可发起本轮推理。 */
    @Transactional(rollbackFor = Exception.class)
    public void start(Owner owner, String id) {
        var row = current(owner, id);
        if (turns.update(null, active(row).eq(KbTurnEntity::getState, "accepted").set(KbTurnEntity::getState, "running")) != 1) {
            throw stopped();
        }
    }

    /** 重验在途或已经写回且待释放的结果。 */
    KbTurnEntity current(Owner owner, String id) {
        return require(owner, id, authorization(owner));
    }

    /** 写回摘要及密文必须与成功终态同事务，迟到结果不能覆盖停止、过期或撤权。 */
    @Transactional(rollbackFor = Exception.class)
    public void complete(Owner owner, String id, ObjectNode result, com.fasterxml.jackson.databind.node.ArrayNode anchors) {
        var row = current(owner, id);
        var metadata = object(row.getBindingsJson());
        metadata.set("anchors", anchors);
        metadata.set("applied", result.path("applied"));
        var content = decrypt(row);
        content.setAll(result);
        String outcome = result.path("outcome").asText();
        if (turns.update(null, active(row).eq(KbTurnEntity::getState, "running")
                .set(KbTurnEntity::getState, "completed").set(KbTurnEntity::getOutcome, outcome)
                .set(KbTurnEntity::getContentEnc, crypto.encryptTurn(binding(row), encode(content)))
                .setSql("bindings_json={0}::jsonb, finished_at=now()", encode(metadata))) != 1) throw stopped();
        audit.record(owner.org(), owner.user(), "kb.turn.completed", "kb_turn", id, Map.of("traceId", id, "result", outcome));
    }

    /** 只存固定原因码，失败不把异常文本或上游正文带到审计。 */
    @Transactional(rollbackFor = Exception.class)
    public void fail(Owner owner, String id, String reason) {
        String state = switch (reason) {
            case "timeout", "disconnected", "save_failed" -> "unknown";
            case "cancelled", "access_revoked" -> "cancelled";
            default -> "failed";
        };
        int count = turns.update(null, new LambdaUpdateWrapper<KbTurnEntity>()
                .eq(KbTurnEntity::getId, id).eq(KbTurnEntity::getOrganizationId, owner.org()).eq(KbTurnEntity::getUserId, owner.user())
                .eq(KbTurnEntity::getWorkspaceId, owner.workspace()).eq(KbTurnEntity::getConversationId, owner.conversation())
                .in(KbTurnEntity::getState, "accepted", "running").set(KbTurnEntity::getReasonCode, reason)
                .set(KbTurnEntity::getState, state).setSql("finished_at=now(), update_time=now()"));
        if (count == 1) audit.record(owner.org(), owner.user(), "kb.turn." + state, "kb_turn", id,
                Map.of("traceId", id, "result", state, "reason", reason));
    }

    /** 按数据库时间控制可写窗口。 */
    private LambdaUpdateWrapper<KbTurnEntity> active(KbTurnEntity row) {
        return new LambdaUpdateWrapper<KbTurnEntity>().eq(KbTurnEntity::getId, row.getId())
                .eq(KbTurnEntity::getOrganizationId, row.getOrganizationId()).eq(KbTurnEntity::getMemberId, row.getMemberId())
                .apply("expires_at > now() AND content_enc IS NOT NULL AND bindings_json->>'revokedAt' IS NULL")
                .setSql("update_time=now()");
    }

    /** 终态竞争失败时不再发送业务内容。 */
    private DenApiException stopped() {
        return DenApiException.conflict("cancelled", "本次回答已停止");
    }

    /** 调用方必须先核验当前主体。 */
    ObjectNode decrypt(KbTurnEntity row) {
        return object(crypto.decryptTurn(binding(row), row.getContentEnc()));
    }

    /** 清空正文和敏感关联，防重信息最多保留到此次获准留存期末。 */
    @Transactional(rollbackFor = Exception.class)
    public void erase(Owner owner, String id) {
        var member = organizations.requireActiveMembership(owner.org(), owner.user());
        var row = turns.selectOne(owned(owner, member.getId()).eq(KbTurnEntity::getId, id).last("FOR UPDATE"));
        if (row == null) throw DenApiException.notFound("消息不可用");
        if ("purged".equals(row.getState())) return;
        turns.update(null, new LambdaUpdateWrapper<KbTurnEntity>().eq(KbTurnEntity::getId, row.getId())
                .set(KbTurnEntity::getState, "purged").set(KbTurnEntity::getContentEnc, null)
                .set(KbTurnEntity::getParentTurnId, null).set(KbTurnEntity::getOutcome, null)
                .set(KbTurnEntity::getReasonCode, "deleted").set(KbTurnEntity::getUpdateUserId, owner.user())
                .setSql("bindings_json='{}', finished_at=COALESCE(finished_at,now()), update_time=now()"));
        audit.record(owner.org(), owner.user(), "kb.turn.deleted", "kb_turn", id, Map.of("traceId", id, "result", "purged"));
    }

    /** 复用服务端运维调度。先删除上次擦除后过期的占位，本批过期正文原子擦除。 */
    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void purgeExpired() {
        try {
            turns.forgetPurged();
            turns.purgeExpired();
        } catch (RuntimeException e) {
            log.error("受管轮次过期清理失败，下一批重试，类型：{}", e.getClass().getSimpleName());
            throw new IllegalStateException("受管轮次过期清理失败");
        }
    }

    /** 本次冻结的范围是有权 ID 集，不重新展开“所有”。 */
    KbScope scope(KbTurnEntity row) {
        return json.convertValue(object(row.getBindingsJson()).get("scope"), KbScope.class);
    }

    /** 认证范围不可由客户端指定。 */
    String binding(KbTurnEntity row) {
        return encode(java.util.List.of(row.getOrganizationId(), row.getMemberId(), row.getUserId(), row.getId(),
                row.getWorkspaceId(), row.getConversationId()));
    }

    /** 不在序列化错误中包含业务输入。 */
    String encode(Object data) {
        try { return json.writeValueAsString(data); }
        catch (JsonProcessingException e) { throw new IllegalStateException("无法保存轮次"); }
    }

    /** 结构异常时不返回部分明文。 */
    ObjectNode object(String value) {
        try { return json.readValue(value, ObjectNode.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException("轮次不可用"); }
    }

    /** 由终端重新确认资料，不静默替换。 */
    private DenApiException changed() {
        return DenApiException.conflict("revision_conflict", "请重新选择资料并确认问题");
    }
}
