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
            "question", "modelAlias", "inventoryRevision", "scope", "kbIds", "topK", "template", "skill");
    private final KbTurnService turns;
    private final KbRetrievalService retrieval;
    private final KbEmbeddingClient models;
    private final KbEvidenceVerifier verifier;
    private final DenSessionFacade sessions;
    private final DenAuditFacade audit;
    private final DenOrganizationFacade organizations;
    private final KbWorkResources resources;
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
        var scope = KbScope.parseForAsk(body);
        var selection = resources.select(owner, body);
        if (!"none".equals(scope.mode()) && selection.question().length() > 6000) {
            throw DenApiException.badRequest("invalid_scope", "含知识检索的提问超过 6000 字，请缩短模板或补充说明");
        }
        var input = new Submission(field(body, "clientMessageId"), selection.question(), field(body, "inventoryRevision"),
                body.containsKey("parentTurnId") ? field(body, "parentTurnId") : null, scope, KbScope.topK(body));
        var receipt = turns.accept(owner, input, selection.bindings(), selection.values());
        var stream = new Stream(identity, owner, receipt, input, selection);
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

    /** 每条连接独立排序，执行权与终态只由数据库决定。 */
    private final class Stream implements Runnable {
        private final DenRequestContext login;
        private final Owner owner;
        private final Receipt receipt;
        private final Submission input;
        private final KbWorkResources.Selection selection;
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
               KbWorkResources.Selection selection) {
            this.login = login;
            this.owner = owner;
            this.receipt = receipt;
            this.input = input;
            this.selection = selection;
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
                if (!detached) release();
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
            KbScope scope = turns.scope(row);
            var context = new KbEmbeddingClient.Context(owner.org(), owner.user(), scope.kbIds(), id, deadline, this::current);
            String query = row.getParentTurnId() == null ? input.question()
                    : turns.content(owner, row.getParentTurnId()).path("question").asText() + "\n" + input.question();
            if ("none".equals(scope.mode())) {
                withoutKnowledge(context, query);
                return;
            }
            status("retrieving");
            Instant searchDeadline = Instant.now().plusSeconds(5);
            var searchContext = new KbEmbeddingClient.Context(owner.org(), owner.user(), scope.kbIds(), id,
                    searchDeadline.isBefore(deadline) ? searchDeadline : deadline, this::current);
            var trip = KbTravelCheck.from(selection);
            String searchQuery = trip == null ? query : trip.searchQuery();
            // 核对不能让调用方用 topK=1 排除另一份冲突标准。达到召回上限时仅给原文，不自动作判断。
            int depth = trip == null ? input.topK() : 20;
            var search = retrieval.search(owner.org(), owner.user(), searchQuery, scope, depth, false, searchContext);
            if (Instant.now().isAfter(searchDeadline)) throw new DenApiException(504, "timeout", "检索超时");
            var raw = verifier.candidates(trip == null ? query : KbTravelCheck.TERMS, json.valueToTree(search.get("hits")));
            var candidates = trip == null ? raw : trip.relevant(raw);
            List<KbEvidenceVerifier.Sentence> selected = trip == null ? verifier.conflict(candidates) : trip.conflict(candidates);
            Optional<KbEmbeddingClient.Answer> generated = Optional.empty();
            String outcome;
            String effectiveInstructions = buildEffectiveInstructions(KbEvidenceVerifier.INSTRUCTIONS);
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
            if (trip != null && "answered".equals(outcome)) {
                if (((List<?>) search.get("hits")).size() >= depth || raw.size() >= 40) {
                    result.putArray("checks").addObject().put("text", "候选条款过多，请限定制度文件后重试或人工核对。")
                            .putArray("citationNumbers");
                } else {
                    result.set("checks", json.valueToTree(trip.checks(selected)));
                }
            } else if ("answered".equals(outcome) && selection.skill() != null
                    && selection.skill().get("steps") instanceof List<?> steps) {
                result.set("checks", json.valueToTree(verifier.reviewSteps(steps, selected)));
            }
            if ("retrieval_only".equals(outcome)) {
                var clues = result.putArray("clues");
                candidates.stream().limit(3).forEach(item -> clues.addObject().put("text", item.text())
                        .put("fileName", item.hit().path("fileName").asText()).put("locator", item.hit().path("locator").asText())
                        .put("sourceVersion", item.hit().path("sourceVersion").asText()));
            }
            saveResult(result, proof.anchors(), generated, row);
        }

        /** 仅使用授权企业资源时走独立核准的空库路由，不扩大为全库检索。 */
        private void withoutKnowledge(KbEmbeddingClient.Context context, String query) throws IOException {
            if (KbTravelCheck.from(selection) != null
                    || selection.skill() != null && selection.skill().get("steps") instanceof List<?> steps
                    && steps.stream().map(Object::toString).anyMatch(step -> step.matches(".*(对照原文|制度|条款|限额|报销标准).*"))) {
                // 明确依赖企业制度的核对不能从模型记忆生成依据，直接告诉员工下一步。
                status("checking");
                var guidance = json.createObjectNode().put("outcome", "answered").put("retrievalMode", "none")
                        .put("answer", "此技能需要核对制度原文。请选择有权访问的知识库或文件后重新发送。");
                guidance.putArray("citations");
                saveResult(guidance, json.createArrayNode(), Optional.empty(), current());
                return;
            }
            status("generating");
            String instructions = buildEffectiveInstructions("""
                    按员工给出的材料和企业要求整理内容，不执行工具，不访问外部系统。
                    未选择知识资料，不得声称已核对企业制度、虚构依据或作出审批结论。仅以纯文本返回。
                    """);
            var answer = models.answer(context, instructions, query)
                    .orElseThrow(() -> new DenApiException(503, "upstream_unavailable", "未配置可用的企业文本模型"));
            status("checking");
            if (answer.content().length() > 16000) throw DenApiException.badRequest("invalid_answer", "回答超过长度限制");
            var result = json.createObjectNode().put("answer", answer.content()).put("outcome", "answered")
                    .put("retrievalMode", "none");
            result.putArray("citations");
            saveResult(result, json.createArrayNode(), Optional.of(answer), current());
        }

        /** 同一份生效记录用于实时展示及断线重开，不采纳客户端自报的版本。 */
        private void saveResult(ObjectNode result, com.fasterxml.jackson.databind.node.ArrayNode anchors,
                                Optional<KbEmbeddingClient.Answer> generated, KbTurnEntity row) {
            var applied = result.putObject("applied");
            applied.setAll((ObjectNode) json.valueToTree(selection.applied()));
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
            current();
            turns.complete(owner, id, result, anchors);
        }

        /** 拼装本次受管问答的确定顺序系统指令：证据核验红线 + 企业强制指令（各生效一次） + 可选无脚本技能步骤。 */
        private String buildEffectiveInstructions(String base) {
            var mandatoryPrompts = selection.instructions();
            var skill = selection.skill();
            StringBuilder sb = new StringBuilder(base);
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
            if (result.has("checks")) evidence.set("checks", result.get("checks"));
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
            // 已受理的工作只因取消、撤权、超时等业务状态中止。断线后仍按原号落库，重连不重算。
            if (!detached) {
                try { send("status", Map.of("phase", phase)); }
                catch (IOException | IllegalStateException closed) { detached = true; }
            }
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
