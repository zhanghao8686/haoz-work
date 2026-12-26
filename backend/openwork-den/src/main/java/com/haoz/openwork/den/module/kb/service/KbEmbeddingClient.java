package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.gateway.api.GatewayInferenceFacade;
import com.haoz.openwork.gateway.api.GatewayInferenceFacade.Purpose;
import com.haoz.openwork.gateway.api.GatewayInferenceFacade.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** 仅构造知识用途与授权范围，凭据、HTTP、计量和主备选择均由网关负责。 */
@Service
@RequiredArgsConstructor
public class KbEmbeddingClient {
    private final GatewayInferenceFacade gateway;
    private final KbInferencePolicy policy;
    private final DenOrganizationFacade organizations;
    private final KbBaseService libraries;

    public record Context(String org, String user, List<Long> kbIds, String turnId, Instant deadline, Runnable recheck) {
        /** 复制范围，防止调用中修改集合。 */
        public Context { kbIds = List.copyOf(kbIds); }

        /** 入库只能从获批规则解析受限身份。 */
        public static Context ingest(String org, long kb) {
            return new Context(org, null, List.of(kb), null, Instant.now().plusSeconds(45), () -> {});
        }

        /** 搜索时主体由登录上下文提供。 */
        public static Context search(String org, String user, List<Long> ids) {
            return new Context(org, user, ids, null, Instant.now().plusSeconds(5), () -> {});
        }

        /** 后台账号不冒充员工。 */
        boolean admin() { return user != null && user.matches("admin:[0-9]+"); }
    }

    public record Answer(String model, String content, String requestId) {}

    /** 员工、管理试跑、入库分别核算。 */
    public Optional<float[]> embed(Context context, String provider, String alias, String text) {
        if (!StringUtils.hasText(provider) || !StringUtils.hasText(alias) || !StringUtils.hasText(text)) return Optional.empty();
        Purpose purpose = context.user() == null ? Purpose.INGEST_EMBED : context.admin() ? Purpose.ADMIN_EMBED : Purpose.QUERY_EMBED;
        return invoke(context, purpose, provider, alias, Map.of("input", text.substring(0, Math.min(6000, text.length()))))
                .flatMap(result -> {
                    var vector = result.body().path("data").path(0).path("embedding");
                    if (!vector.isArray() || vector.isEmpty() || vector.size() > 16000) return Optional.empty();
                    float[] values = new float[vector.size()];
                    for (int i = 0; i < vector.size(); i++) {
                        if (!vector.get(i).isNumber() || !Float.isFinite(vector.get(i).floatValue())) return Optional.empty();
                        values[i] = vector.get(i).floatValue();
                    }
                    return Optional.of(values);
                });
    }

    /** 排名索引仅在本次候选中有效，拒绝越界、重复或非数值结果。 */
    public Optional<Map<Integer, Double>> rerank(Context context, String provider, String alias,
                                                  String query, List<String> documents) {
        if (documents.isEmpty() || !StringUtils.hasText(provider) || !StringUtils.hasText(alias)) return Optional.empty();
        return invoke(context, context.admin() ? Purpose.ADMIN_RERANK : Purpose.RERANK, provider, alias,
                Map.of("query", query, "documents", documents, "top_n", documents.size())).flatMap(result -> {
            var rows = result.body().path("results");
            if (!rows.isArray() || rows.isEmpty()) return Optional.empty();
            Map<Integer, Double> scores = new LinkedHashMap<>();
            for (var row : rows) {
                var index = row.path("index");
                var score = row.path("relevance_score");
                if (!index.isIntegralNumber() || !index.canConvertToInt() || index.intValue() < 0
                        || index.intValue() >= documents.size() || !score.isNumber() || !Double.isFinite(score.doubleValue())
                        || scores.put(index.intValue(), score.doubleValue()) != null) return Optional.empty();
            }
            return Optional.of(scores);
        });
    }

    /** 生成只能从已受理的员工轮次发起，模型由服务器策略选定。 */
    public Optional<Answer> answer(Context context, String system, String question) {
        if (context.admin() || context.user() == null || !StringUtils.hasText(context.turnId())) return Optional.empty();
        return chat(context, Purpose.ANSWER, null, system, question);
    }

    /** 文档加工与图谱提取不能借用员工身份。 */
    Optional<String> extract(String org, long kb, Purpose purpose, String alias, String system, String content) {
        if ((purpose != Purpose.INGEST_QA && purpose != Purpose.GRAPH) || !StringUtils.hasText(alias)) return Optional.empty();
        return chat(Context.ingest(org, kb), purpose, alias, system, content).map(Answer::content);
    }

    /** 只取回答正文，拒绝透出供应方扩展字段和错误。 */
    private Optional<Answer> chat(Context context, Purpose purpose, String alias, String system, String text) {
        return invoke(context, purpose, null, alias, Map.of("temperature", 0, "messages", List.of(
                Map.of("role", "system", "content", system), Map.of("role", "user", "content", text))))
                .map(result -> new Answer(result.model(), result.body().path("choices").path(0)
                        .path("message").path("content").asText(""), result.requestId()))
                .filter(result -> !result.content().isBlank());
    }

    /** 明确区分没有获批路由与实际调用失败；多个主路由不能猜测。 */
    private Optional<Result> invoke(Context context, Purpose purpose, String provider, String alias, Map<String, Object> inputs) {
        var approved = policy.getRules().stream().filter(rule -> rule.covers(context, purpose)).toList();
        var primary = approved.stream().filter(rule -> !StringUtils.hasText(rule.backupFor())
                && (alias == null || alias.equals(rule.alias())) && (provider == null || provider.equals(rule.providerId()))).toList();
        if (primary.size() != 1) return Optional.empty();
        var rule = primary.get(0);
        boolean ingest = purpose == Purpose.INGEST_EMBED || purpose == Purpose.INGEST_QA || purpose == Purpose.GRAPH;
        String user = ingest ? rule.ingestionUserId() : context.user();
        if (!StringUtils.hasText(user)) return Optional.empty();
        String role;
        try {
            role = verify(context, user, ingest);
        } catch (DenApiException denied) {
            if (ingest) return Optional.empty();
            throw denied;
        }
        var backups = approved.stream().filter(other -> rule.alias().equals(other.backupFor())
                && (!ingest || Objects.equals(other.ingestionUserId(), user))).map(KbInferencePolicy.Rule::target).toList();
        Runnable recheck = () -> {
            context.recheck().run();
            if (!role.equals(verify(context, user, ingest))) throw DenApiException.forbidden("调用权限已变更");
        };
        return gateway.infer(new GatewayInferenceFacade.Call(context.org(), user, role, purpose, context.turnId(),
                context.deadline(), rule.dataClass(), rule.target(), backups, recheck, send ->
                organizations.dispatch(context.org(), () -> {
                    recheck.run();
                    send.run();
                    return null;
                })), inputs);
    }

    /** 校验组织、身份与来源；入库账号只按规则中明确列出的库和用途获得处理资格。 */
    private String verify(Context context, String user, boolean ingest) {
        var org = context.org();
        if (organizations.managedWork(org) != DenOrganizationFacade.ManagedWork.KNOWLEDGE) {
            throw DenApiException.forbidden("知识服务未开启");
        }
        if (ingest || context.admin()) {
            for (var kb : context.kbIds()) {
                if (!"active".equals(libraries.requireKbInOrg(org, kb).getStatus())) throw DenApiException.notFound("资料不可用");
            }
            if (context.admin()) return "operator";
        }
        String role = organizations.requireActiveMembership(org, user).getRole();
        if (ingest ? !"member".equals(role)
                : !context.kbIds().isEmpty()
                    && !libraries.resolveAuthorizedKbIds(org, user, role, context.kbIds(), false).containsAll(context.kbIds())) {
            throw DenApiException.forbidden("资料权限已变更");
        }
        return role;
    }
}
