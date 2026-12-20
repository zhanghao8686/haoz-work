package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbEmbeddingClient;
import com.haoz.openwork.den.module.kb.service.KbInferencePolicy;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbRetrievalService;
import com.haoz.openwork.den.module.kb.service.KbScope;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.gateway.api.GatewayInferenceFacade.Purpose;
import com.haoz.openwork.gateway.module.access.domain.form.GwModelAccessRuleForm;
import com.haoz.openwork.gateway.module.access.service.GwModelAccessService;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.haoz.openwork.gateway.module.route.domain.form.GwModelRouteForm;
import com.haoz.openwork.gateway.module.route.service.GwModelRouteService;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 只使用回环上游；验证真实 HTTP 尝试和独立事务产生的账目。 */
@SpringBootTest(classes = AdminApplication.class, properties = "openwork.gateway.max-billable-tokens=100")
class KbInferenceTest {
    @Autowired DenOrganizationService orgs;
    @Autowired DenAuthService auth;
    @Autowired KbBaseService libraries;
    @Autowired KbIngestionService documents;
    @Autowired KbEmbeddingClient client;
    @Autowired KbInferencePolicy policy;
    @Autowired GwCatalogService catalog;
    @Autowired GwModelAccessService access;
    @Autowired GwModelRouteService routes;
    @Autowired GwQuotaGuardService quota;
    @Autowired JdbcTemplate db;
    private ManagedKnowledgeFixture f;
    private String primary, backup, address, modelId;
    private HttpServer upstream;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final CountDownLatch received = new CountDownLatch(1), release = new CountDownLatch(1);
    private volatile int status = 200;
    @Autowired private KbRetrievalService retrieval;
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private final String turn = UUID.randomUUID().toString();

    /** 以真实组织、库和两条独立目录记录建立受控路由。 */
    @BeforeEach
    void setup() throws Exception {
        f = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        db.update("UPDATE den.den_organization SET feature_flags_json='{\"managedWork\":{\"knowledgeChat\":true}}' WHERE id=?", f.org());
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                calls.add(path);
                sent.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                if (status == 0) {
                    received.countDown();
                    try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return;
                }
                byte[] body = """
                        {"choices":[{"message":{"content":"answer"}}],"data":[{"embedding":[1,2]}],
                        "results":[{"index":0,"relevance_score":0.9}],"usage":{"prompt_tokens":7,"completion_tokens":3}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(path.startsWith("/primary/") ? status : 200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        upstream.start();
        address = "http://127.0.0.1:" + upstream.getAddress().getPort();
        backup = addModel("backup");
        primary = addModel("primary");
        var route = new GwModelRouteForm();
        route.setProviderId(backup);
        route.setUpstreamModelId("backup");
        route.setEnabled(true);
        route.setPriority(1);
        routes.replaceRoutes(f.org(), "gwm_primary", List.of(route));
    }

    /** 避免把试验授权带到同进程的其他用例。 */
    @AfterEach
    void stop() {
        release.countDown();
        policy.setRules(List.of());
        if (upstream != null) upstream.stop(0);
    }

    /** 两路价格不同，备用不能沿用主路价格。 */
    private String addModel(String name) {
        var provider = new GwProviderCreateForm();
        provider.setProtocolFamily("openai");
        provider.setName(name);
        provider.setBaseUrl(address + "/" + name + "/v1");
        provider.setApiKey(UUID.randomUUID().toString());
        String id = catalog.createProvider(f.org(), provider).getId();
        var model = new GwModelCatalogForm();
        model.setProviderId(id);
        model.setGatewayModelId("gwm_" + name);
        model.setUpstreamModelName(name);
        model.setDisplayName(name);
        model.setInputPricePerMillion("primary".equals(name) ? BigDecimal.ONE : BigDecimal.TEN);
        model.setOutputPricePerMillion(model.getInputPricePerMillion());
        modelId = catalog.addModel(f.org(), model).getId();
        return id;
    }

    /** 批准精确的组织、库、能力、目的地和上游模型。 */
    private KbInferencePolicy.Rule rule(String name, Purpose purpose, String worker) {
        return new KbInferencePolicy.Rule(f.org(), Set.of(f.library()), "knowledge", purpose,
                name.equals("primary") ? primary : backup, "gwm_" + name, name, address + "/" + name + "/v1",
                name.equals("primary") ? null : "gwm_primary", worker, Set.of("admin:1"));
    }

    /** 员工不能修改已选的内部身份和目的地。 */
    private KbEmbeddingClient.Context employee() {
        return new KbEmbeddingClient.Context(f.org(), f.employee(), List.of(f.library()), turn,
                Instant.now().plusSeconds(10), () -> {});
    }

    /** 同一查询不同来源策略分别授权，向量、关键词排序必须从强到弱。 */
    @Test
    void ranksAndIsolatesBeforeRerank() {
        var second = Long.parseLong(libraries.createKb(f.org(), Map.of("name","另一范围","visibility","all_members"),
                "admin:1","测试").get("id").toString());
        documents.uploadAndProcessDocument(f.org(), second, "差旅报销管理办法.txt",
                "住宿 OTHER-SCOPE".getBytes(StandardCharsets.UTF_8), "direct", 500, 0, null, false, "admin:1", "测试");
        var strongest = documents.uploadAndProcessDocument(f.org(), f.library(), "标准.txt",
                "住宿".getBytes(StandardCharsets.UTF_8), "direct", 500, 0, null, false, "admin:1", "测试");
        var hits = (List<?>) retrieval.hitTestForAdmin(f.org(),List.of(f.library()),"住宿",2,"keyword").get("hits");
        assertThat(((Map<?,?>)hits.get(0)).get("documentId")).isEqualTo(strongest.get("id"));
        db.update("update knowledge.kb_base set rerank_provider_id=?, rerank_model='gwm_primary', " +
                "embedding_provider_id=?, embedding_model='gwm_primary', embedding_dim=2 where id in (?,?)", primary, primary, f.library(), second);
        db.update("update knowledge.kb_chunk set embedding='[1,2]'::public.vector, embedding_dim=2 where document_id=?", f.document());
        db.update("update knowledge.kb_chunk set embedding='[2,1]'::public.vector, embedding_dim=2 where document_id=?",
                Long.parseLong(strongest.get("id").toString()));
        policy.setRules(List.of(rule("primary", Purpose.ADMIN_EMBED, null)));
        var nearest = (List<?>) retrieval.hitTestForAdmin(f.org(), List.of(f.library()), "住宿", 2, "vector", "admin:1").get("hits");
        assertThat(((Map<?,?>)nearest.get(0)).get("documentId")).isEqualTo(String.valueOf(f.document()));
        sent.clear();
        policy.setRules(List.of(rule("primary", Purpose.QUERY_EMBED, null), rule("primary", Purpose.RERANK, null)));
        var res = retrieval.searchForMember(f.org(),f.employee(),"member","住宿",List.of(f.library(),second),5,false);
        assertThat(res.toString()).contains("OTHER-SCOPE");
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1)).contains("400 元").doesNotContain("OTHER-SCOPE");
        sent.clear();
        var subset = new KbScope("documents", List.of(f.library()), List.of(Long.parseLong(strongest.get("id").toString())));
        var selected = retrieval.search(f.org(), f.employee(), "住宿", subset, 5, false, null);
        assertThat((List<?>) selected.get("hits")).hasSize(1);
        assertThat(sent).hasSize(2).allMatch(s -> !s.contains("400 元") && !s.contains("OTHER-SCOPE"));
        db.update("update knowledge.kb_base set rerank_provider_id=?,rerank_model='gwm_backup' where id=?", backup, second);
        policy.setRules(List.of(rule("primary", Purpose.RERANK, null),
                new KbInferencePolicy.Rule(f.org(), Set.of(second), "knowledge", Purpose.RERANK, backup,
                        "gwm_backup", "backup", address + "/backup/v1", null, null, Set.of())));
        sent.clear();
        retrieval.searchForMember(f.org(), f.employee(), "member", "住宿", List.of(second, f.library()), 5, false);
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0)).contains("400 元").doesNotContain("OTHER-SCOPE");
        assertThat(sent.get(1)).contains("OTHER-SCOPE").doesNotContain("400 元");
    }

    /** 无审批、无权、禁用和无预算均不外发。 */
    @Test
    void rejectsBeforeSending() {
        assertThat(client.answer(employee(), "s", "q")).isEmpty();
        policy.setRules(List.of(rule("primary", Purpose.ANSWER, null)));
        var role = new GwModelAccessRuleForm();
        role.setSubjectType("role");
        role.setSubjectId("admin");
        role.setAllowFlag(true);
        access.replaceRules(f.org(), modelId, List.of(role));
        assertThat(access.isModelAllowedForMember(f.org(), modelId, f.employee(), null)).isFalse();
        assertThat(client.answer(employee(), "s", "q")).isEmpty();
        access.replaceRules(f.org(), modelId, List.of());
        db.update("UPDATE gateway.gw_model_catalog SET enabled_flag=0 WHERE id=?", modelId);
        assertThat(client.answer(employee(), "s", "q")).isEmpty();
        db.update("UPDATE gateway.gw_model_catalog SET enabled_flag=1 WHERE id=?", modelId);
        var limit = new GwQuotaPolicyForm();
        limit.setDailyTokenLimit(99L);
        quota.upsertPolicy(f.org(), "member", f.employee(), limit);
        assertThatThrownBy(() -> client.answer(employee(), "s", "q")).isInstanceOfSatisfying(
                DenApiException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(429));
        assertThat(calls).isEmpty();
    }

    /** 每个用途使用显式获准身份，不借用组织所有者。 */
    @Test
    void recordsPurposeAndIdentity() {
        var ingest = KbEmbeddingClient.Context.ingest(f.org(), f.library());
        var admin = KbEmbeddingClient.Context.search(f.org(), "admin:1", List.of(f.library()));
        policy.setRules(List.of(rule("primary", Purpose.INGEST_EMBED, null)));
        assertThat(client.embed(ingest, primary, "gwm_primary", "d")).isEmpty();
        policy.setRules(List.of(rule("primary", Purpose.INGEST_EMBED, f.other()),
                rule("primary", Purpose.QUERY_EMBED, null), rule("primary", Purpose.RERANK, null),
                rule("primary", Purpose.ADMIN_EMBED, null)));
        assertThat(client.embed(ingest, primary, "gwm_primary", "d")).isPresent();
        assertThat(client.embed(employee(), primary, "gwm_primary", "q")).isPresent();
        assertThat(client.rerank(employee(), primary, "gwm_primary", "q", List.of("d"))).isPresent();
        assertThat(client.embed(admin, primary, "gwm_primary", "q")).isPresent();
        orgs.revokeMember(f.org(), f.other());
        assertThat(client.embed(ingest, primary, "gwm_primary", "d")).isEmpty();
        assertThat(calls).hasSize(4);
        assertThat(db.queryForList("SELECT usage_purpose||':'||user_id FROM gateway.gw_usage_log WHERE organization_id=? AND api_key_id IS NULL",
                String.class, f.org())).containsExactlyInAnyOrder("ingest_embed:" + f.other(), "query_embed:" + f.employee(),
                "rerank:" + f.employee(), "admin_embed:admin:1");
    }

    /** 只有独立核准的备用模型可接替，按实际路由结算。 */
    @Test
    void approvesEachAttempt() {
        status = 503;
        var main = rule("primary", Purpose.ANSWER, null);
        policy.setRules(List.of(main, rule("backup", Purpose.QUERY_EMBED, null)));
        assertThatThrownBy(() -> client.answer(employee(), "s", "q")).isInstanceOf(DenApiException.class);
        assertThat(calls).hasSize(1);
        policy.setRules(List.of(main, rule("backup", Purpose.ANSWER, null)));
        assertThat(client.answer(employee(), "s", "q").orElseThrow().model()).isEqualTo("backup");
        assertThat(calls).containsExactly("/primary/v1/chat/completions", "/primary/v1/chat/completions", "/backup/v1/chat/completions");
        assertThat(db.queryForObject("SELECT count(distinct request_id) FROM gateway.gw_usage_log WHERE turn_id=?", Integer.class, turn)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT estimated_cost FROM gateway.gw_usage_log WHERE turn_id=? AND provider_id=?",
                BigDecimal.class, turn, backup)).isEqualByComparingTo("0.000100");
    }

    /** 取消必须停止等待，不因取消再调用备用。 */
    @Test
    void cancelsWithoutRetry() throws Exception {
        status = 0;
        policy.setRules(List.of(rule("primary", Purpose.ANSWER, null), rule("backup", Purpose.ANSWER, null)));
        var pool = Executors.newSingleThreadExecutor();
        try {
            var task = pool.submit(() -> client.answer(employee(), "s", "q"));
            assertThat(received.await(4, TimeUnit.SECONDS)).isTrue();
            task.cancel(true);
            pool.shutdown();
            assertThat(pool.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
            assertThat(calls).hasSize(1);
            assertThat(db.queryForObject("SELECT attempt_state FROM gateway.gw_usage_log WHERE turn_id=?", String.class, turn)).isEqualTo("unknown");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
