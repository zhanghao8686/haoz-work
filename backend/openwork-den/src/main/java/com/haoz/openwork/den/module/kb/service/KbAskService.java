package com.haoz.openwork.den.module.kb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenSessionFacade;
import com.haoz.openwork.den.api.DenAuditFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.kb.domain.entity.KbTurnEntity;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Owner;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Receipt;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Submission;
import com.haoz.openwork.den.module.resource.service.DenManagedPromptService;
import com.haoz.openwork.den.module.resource.service.DenScriptlessSkillService;
import com.haoz.openwork.gateway.api.GatewayUsageFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 受管知识问答只经服务端检索及网关；把已核对的完整结论作为一次增量释放。 */
@Service
@RequiredArgsConstructor
public class KbAskService {
    private static final Set<String> INPUTS = Set.of("workspaceId", "sessionId", "clientMessageId", "parentTurnId",
            "question", "modelAlias", "inventoryRevision", "scope", "kbIds", "topK", "templateId", "skillId");
    private final KbTurnService turns;
    private final KbRetrievalService retrieval;
    private final KbEmbeddingClient models;
    private final KbEvidenceVerifier verifier;
    private final DenSessionFacade sessions;
    private final DenAuditFacade audit;
    private final DenOrganizationFacade organizations;
    private final DenManagedPromptService promptService;
    private final DenScriptlessSkillService skillService;
    private final GatewayUsageFacade usage;
    private final ObjectMapper json;
    private final ThreadPoolTaskExecutor kbAnswerExecutor;
    private final Set<Stream> streams = ConcurrentHashMap.newKeySet();
    @Value("${openwork.kb.answer-timeout-ms:60000}")
    private int timeoutMs;

    /** 等待上游期间保活，注释不占用业务帧序号。 */
    @Scheduled(fixedDelay = 15000)
    public void heartbeat() {
        streams.forEach(Stream::ping);
    }

    /** 轮询共享终态并中止等待中的 HTTP 调用，空闲时不访问数据库。 */
    @Scheduled(fixedDelay = 200)
    public void stopCancelled() {
        if (streams.isEmpty()) return;
        var stopped = turns.stoppedIds(streams.stream().map(stream -> stream.id).distinct().toList());
        streams.forEach(stream -> { if (stopped.containsKey(stream.id)) stream.interrupt(stopped.get(stream.id)); });
    }

    /** SSE 前确定协议、身份、范围、版本和幂等结果；新老参数不得混淆。 */
    public SseEmitter ask(DenRequestContext identity, String contract, Map<String, Object> body) {
        if (!"managed-v1".equals(contract)) throw new DenApiException(426, "client_upgrade_required", "请升级客户端");
        if (!INPUTS.containsAll(body.keySet()) || !"enterprise-default".equals(body.getOrDefault("modelAlias", "enterprise-default"))) {
            throw DenApiException.badRequest("invalid_scope", "当前不支持指定模型、附件、工具或其他指令");
        }
        var owner = new Owner(identity.getOrganizationId(), identity.getUserId(), field(body, "workspaceId"), field(body, "sessionId"));
        String templateId = optionalField(body, "templateId");
        String skillId = optionalField(body, "skillId");
        Map<String, Object> selectedSkill = skillId != null
                ? skillService.requireAuthorizedSkill(identity.getOrganizationId(), identity.getUserId(), identity.getRole(), skillId)
                : null;
        var input = new Submission(field(body, "clientMessageId"), field(body, "question"), field(body, "inventoryRevision"),
                body.containsKey("parentTurnId") ? field(body, "parentTurnId") : null, KbScope.parse(body), KbScope.topK(body));
        var receipt = turns.accept(owner, input);
        var stream = new Stream(identity, owner, receipt, input, templateId, selectedSkill);
        try {
            kbAnswerExecutor.execute(stream);
        } catch (TaskRejectedException busy) {
            if (receipt.fresh()) turns.fail(owner, receipt.id(), "busy");
            throw new DenApiException(503, "busy", "当前问答较多，请稍后再试");
        }
        return stream.emitter;
    }

    /** 不能把数组、对象或空值转成问题或 ID。 */
    private String field(Map<String, Object> body, String key) {
        if (body.get(key) instanceof String text && !text.isBlank()) return text;
        throw DenApiException.badRequest("invalid_scope", "缺少或无效的字段：" + key);
    }

    /** 可选字符串字段，空白视作未传。 */
    private String optionalField(Map<String, Object> body, String key) {
        Object val = body.get(key);
        if (val == null) return null;
        if (val instanceof String text) {
            String t = text.trim();
            return t.isEmpty() ? null : t;
        }
        throw DenApiException.badRequest("invalid_scope", "无效的字段：" + key);
    }

    /** 每条连接独立排序，执行权与终态只由数据库决定。 */
    private final class Stream implements Runnable {
        private final DenRequestContext login;
        private final Owner owner;
        private final Receipt receipt;
        private final Submission input;
        private final String templateId;
        private final Map<String, Object> selectedSkill;
        private final String id;
        private final Instant deadline = Instant.now().plusMillis(timeoutMs);
        private final SseEmitter emitter = new SseEmitter(timeoutMs + 3000L);
        private String requestId;
        private int sequence;
        private boolean terminal;
        private volatile boolean detached;
        private Thread worker;
        private volatile String stopReason;

        /** 异步线程只使用请求时确定的身份，不依赖线程本地登录状态。 */
        Stream(DenRequestContext login, Owner owner, Receipt receipt, Submission input,
               String templateId, Map<String, Object> selectedSkill) {
            this.login = login;
            this.owner = owner;
            this.receipt = receipt;
            this.input = input;
            this.templateId = templateId;
            this.selectedSkill = selectedSkill;
            this.id = receipt.id();
            this.requestId = id;
            emitter.onError(error -> detached = true);
            emitter.onTimeout(() -> detached = true);
        }

        /** 失败只回传白名单原因码；写入失败不假报完成。 */
        @Override
        public void run() {
            synchronized (this) { worker = Thread.currentThread(); }
            try {
                var row = current();
                requestId = turns.object(row.getBindingsJson()).path("requestId").asText();
                send("accepted", Map.of("turnId", id, "requestId", requestId));
                streams.add(this);
                if (receipt.fresh()) {
                    turns.start(owner, id);
                    answer(row);
                }
                release();
            } catch (DenApiException ex) {
                error(switch (ex.getCode()) {
                    case "cancelled", "timeout", "quota_exceeded", "upstream_unavailable", "source_changed" -> ex.getCode();
                    case "not_found", "forbidden", "feature_disabled", "unauthorized", "expired" -> "access_revoked";
                    case "revision_conflict" -> "source_changed";
                    default -> ex.getHttpStatus() == 429 ? "quota_exceeded" : "request_failed";
                });
            } catch (IOException | java.io.UncheckedIOException | InterruptedException disconnected) {
                error(disconnected instanceof InterruptedException ? "cancelled" : "disconnected");
            } catch (RuntimeException failure) {
                error("save_failed");
            } finally {
                synchronized (this) { worker = null; }
                streams.remove(this);
                emitter.complete();
            }
        }

        /** 与退出线程池互斥，避免迟到的停止信号误伤下一项工作。 */
        private synchronized void interrupt(String reason) {
            if (worker != null && !terminal && stopReason == null) {
                stopReason = reason;
                worker.interrupt();
            }
        }

        /** 重验登录、组织、当前轮次、资料和取消状态。 */
        private KbTurnEntity current() {
            if (Thread.currentThread().isInterrupted()) throw DenApiException.conflict("cancelled", "已停止");
            if (!Instant.now().isBefore(deadline)) throw new DenApiException(504, "timeout", "问答超时");
            sessions.lockSession(login);
            var row = turns.current(owner, id);
            if ("cancelled".equals(row.getState())) throw DenApiException.conflict("cancelled", "已停止");
            return row;
        }

        /** 追问只从本人相同范围的父轮次读取上下文，不接受客户端拼接的企业历史。 */
        private void answer(KbTurnEntity row) throws IOException {
            status("retrieving");
            KbScope scope = turns.scope(row);
            var context = new KbEmbeddingClient.Context(owner.org(), owner.user(), scope.kbIds(), id, deadline, this::current);
            Instant searchDeadline = Instant.now().plusSeconds(5);
            var searchContext = new KbEmbeddingClient.Context(owner.org(), owner.user(), scope.kbIds(), id,
                    searchDeadline.isBefore(deadline) ? searchDeadline : deadline, this::current);
            String query = input.question();
            if (row.getParentTurnId() != null) {
                String prior = turns.content(owner, row.getParentTurnId()).path("question").asText();
                if (prior.length() + query.length() < 6000) query = prior + "\n" + query;
            }
            var search = retrieval.search(owner.org(), owner.user(), query, scope, input.topK(), false, searchContext);
            if (Instant.now().isAfter(searchDeadline)) throw new DenApiException(504, "timeout", "检索超时");
            var candidates = verifier.candidates(query, json.valueToTree(search.get("hits")));
            List<KbEvidenceVerifier.Sentence> selected = verifier.conflict(candidates);
            Optional<KbEmbeddingClient.Answer> generated = Optional.empty();
            String outcome;
            var mandatoryPrompts = promptService.listMandatoryInstructions(owner.org(), owner.user(), login.getRole());
            String effectiveInstructions = buildEffectiveInstructions(mandatoryPrompts, selectedSkill);
            if (candidates.isEmpty()) {
                outcome = "no_evidence";
            } else if (!selected.isEmpty()) {
                outcome = "conflict";
            } else {
                status("generating");
                try {
                    generated = models.answer(context, effectiveInstructions, turns.encode(Map.of("question", query,
                            "candidates", candidates.stream().map(KbEvidenceVerifier.Sentence::candidate).toList())));
                } catch (DenApiException ex) {
                    if (ex.getHttpStatus() != 503) throw ex;
                }
                selected = generated.map(a -> verifier.verify(candidates, a.content())).orElseGet(List::of);
                outcome = generated.isEmpty() ? "retrieval_only" : selected.isEmpty() ? "no_evidence" : "answered";
            }
            status("checking");
            var proof = verifier.proof(owner.org(), selected);
            var result = json.createObjectNode().put("answer", proof.answer()).put("outcome", outcome)
                    .put("retrievalMode", search.get("retrievalMode").toString());
            result.set("citations", proof.citations());
            if ("retrieval_only".equals(outcome)) {
                var clues = result.putArray("clues");
                candidates.stream().limit(3).forEach(item -> clues.addObject().put("text", item.text())
                        .put("fileName", item.hit().path("fileName").asText()).put("locator", item.hit().path("locator").asText())
                        .put("sourceVersion", item.hit().path("sourceVersion").asText()));
            }
            var applied = result.putObject("applied");
            applied.put("requestId", requestId);
            var attempts = usage.turnAttempts(owner.org(), owner.user(), id);
            boolean pending = attempts.stream().anyMatch(a -> Set.of("unknown", "reserved").contains(a.attemptState())
                    || Set.of("unpriced", "unmetered").contains(a.costState()));
            applied.put("usageState", attempts.isEmpty() ? "not_called" : pending ? "pending" : "recorded");
            generated.ifPresent(a -> {
                applied.put("model", a.model()).put("attemptId", a.requestId());
                attempts.stream().filter(t -> t.requestId().equals(a.requestId())).findFirst()
                        .ifPresent(t -> applied.put("modelAlias", t.modelAlias()));
            });
            var sources = applied.putArray("knowledgeSources");
            for (var grant : turns.object(row.getBindingsJson()).path("grants")) {
                sources.addObject().put("id", grant.path("id").asText()).put("revision", grant.path("revision").asText());
            }
            if (!mandatoryPrompts.isEmpty()) {
                var promptArr = applied.putArray("mandatoryPromptIds");
                mandatoryPrompts.forEach(p -> promptArr.add(String.valueOf(p.get("id"))));
            }
            if (templateId != null) {
                applied.put("templateId", templateId);
            }
            if (selectedSkill != null) {
                applied.put("skillId", String.valueOf(selectedSkill.get("id")));
                applied.put("skillName", String.valueOf(selectedSkill.get("name")));
                applied.put("skillVersion", String.valueOf(selectedSkill.get("version")));
            }
            current();
            turns.complete(owner, id, result, proof.anchors());
        }

        /** 拼装本次受管问答的确定顺序系统指令：证据核验红线 + 企业强制指令（各生效一次） + 可选无脚本技能步骤。 */
        @SuppressWarnings("unchecked")
        private String buildEffectiveInstructions(List<Map<String, Object>> mandatoryPrompts, Map<String, Object> skill) {
            StringBuilder sb = new StringBuilder(KbEvidenceVerifier.INSTRUCTIONS);
            if (mandatoryPrompts != null && !mandatoryPrompts.isEmpty()) {
                sb.append("\n【企业强制指令】\n");
                for (int i = 0; i < mandatoryPrompts.size(); i++) {
                    Map<String, Object> p = mandatoryPrompts.get(i);
                    sb.append(i + 1).append(". ").append(p.getOrDefault("content", "")).append("\n");
                }
            }
            if (skill != null) {
                sb.append("\n【已选企业核对技能：").append(skill.get("name"))
                        .append("（v").append(skill.get("version")).append("）】\n");
                if (skill.get("steps") instanceof List<?> steps) {
                    int idx = 1;
                    for (Object st : steps) {
                        sb.append(idx++).append(". ").append(st).append("\n");
                    }
                }
            }
            return sb.toString();
        }

        /** 断线重连只等原状态；只有已提交的核验结果才可进入受限帧。 */
        private void release() throws IOException, InterruptedException {
            KbTurnEntity row = current();
            while (Set.of("accepted", "running").contains(row.getState())) {
                Thread.sleep(500);
                row = current();
            }
            if (!"completed".equals(row.getState())) {
                error(row.getReasonCode() == null ? "request_failed" : row.getReasonCode());
                return;
            }
            ObjectNode result = turns.decrypt(row);
            var evidence = json.createObjectNode().put("retrievalMode", result.path("retrievalMode").asText());
            evidence.set("hits", result.path("citations"));
            if (result.has("clues")) evidence.set("clues", result.get("clues"));
            releaseFrame("citations", evidence);
            if (!result.path("answer").asText().isEmpty()) {
                releaseFrame("delta", Map.of("content", result.path("answer").asText()));
            }
            releaseFrame("done", Map.of("ok", true, "outcome", row.getOutcome(), "turnId", id, "applied", result.path("applied")));
        }

        /** 每一帧单独与撤权互斥，不在等待下一帧或生成时持锁。 */
        private void releaseFrame(String event, Object data) {
            organizations.dispatch(owner.org(), () -> {
                current();
                try { send(event, data); }
                catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                return null;
            });
        }

        /** 发送阶段进度不附加任何候选内容。 */
        private void status(String phase) throws IOException {
            current();
            audit.record(owner.org(), owner.user(), "kb.turn." + phase, "kb_turn", id,
                    Map.of("traceId", id, "result", phase));
            send("status", Map.of("phase", phase));
        }

        /** 单一事件出口，终态互斥且带连续序号。 */
        private synchronized void send(String event, Object data) throws IOException {
            if (terminal) return;
            if (detached) throw new IOException("连接已关闭");
            var payload = json.<ObjectNode>valueToTree(data).put("seq", ++sequence);
            if (event.equals("done") || event.equals("error")) terminal = true;
            emitter.send(SseEmitter.event().name(event).data(payload, MediaType.APPLICATION_JSON));
        }

        /** 网络断开不等于用户主动停止，受理记录用于随后恢复。 */
        private synchronized void ping() {
            if (terminal || detached) return;
            try { emitter.send(SseEmitter.event().comment("keep-alive")); }
            catch (IOException | IllegalStateException ignored) { detached = true; }
        }

        /** 重连观察者失败不能改执行者状态。 */
        private void error(String code) {
            if (terminal) return;
            if (stopReason != null) code = stopReason;
            if (receipt.fresh()) {
                try { turns.fail(owner, id, code); }
                catch (RuntimeException ignored) { code = "save_failed"; }
            }
            try { send("error", Map.of("code", code, "requestId", requestId, "retryable", false)); }
            catch (IOException | IllegalStateException ignored) { /* 连接已关闭，由客户端按消息号查态。 */ }
        }
    }
}
