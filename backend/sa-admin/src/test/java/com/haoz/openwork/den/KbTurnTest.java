package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbScope;
import com.haoz.openwork.den.module.kb.service.KbTurnRetention;
import com.haoz.openwork.den.module.kb.service.KbTurnService;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Owner;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Submission;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 真实并发事务与独立的合成密钥，不依赖组织的正式留存配置。 */
@SpringBootTest(classes = AdminApplication.class)
class KbTurnTest {
    @Autowired DenOrganizationService orgs;
    @Autowired DenAuthService auth;
    @Autowired KbBaseService libraries;
    @Autowired KbIngestionService documents;
    @Autowired DenManagedResourceService resources;
    @Autowired KbTurnService turns;
    @Autowired KbTurnRetention policy;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate transactions;
    private ManagedKnowledgeFixture f;
    private Owner owner;
    private String revision;

    /** 每个上下文使用独立随机密钥。 */
    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        for (var name : List.of("TURN", "DIGEST")) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            registry.add("OPENWORK_CRYPTO_" + name + "_KEY_V1", () -> Base64.getEncoder().encodeToString(bytes));
        }
    }

    /** 只为本次合成组织配置留存。 */
    @BeforeEach
    void prepare() {
        f = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        db.update("update den.den_organization set feature_flags_json='{\"managedWork\":{\"knowledgeChat\":true}}' where id=?", f.org());
        owner = new Owner(f.org(), f.employee(), "workspace", "conversation");
        revision = resources.getResourceSnapshot(f.org(), f.employee()).getRevision();
        policy.setDays(Map.of(f.org(), 1));
    }

    /** 不把合成授权带到其他用例。 */
    @AfterEach
    void reset() { policy.setDays(Map.of()); }

    /** 问题和父轮次可变，其他内容保持相同。 */
    private Submission submit(String question, String parent) {
        return new Submission("message", question, revision, parent, new KbScope("kbs", List.of(f.library()), List.of()), 5);
    }

    /** 并发提交只允许一个工作者，同号变更整轮拒绝。 */
    @Test
    void reservesOnceAndBindsIdentity() throws Exception {
        var pool = Executors.newFixedThreadPool(4);
        var start = new CountDownLatch(1);
        var request = submit("合成敏感文本-400", null);
        try {
            var jobs = IntStream.range(0, 4).mapToObj(i -> pool.submit(() -> {
                start.await();
                return turns.accept(owner, request);
            })).toList();
            start.countDown();
            int first = 0;
            var ids = new java.util.HashSet<String>();
            for (var job : jobs) {
                var receipt = job.get(10, TimeUnit.SECONDS);
                if (receipt.fresh()) first++;
                ids.add(receipt.id());
            }
            assertThat(first).isOne();
            assertThat(ids).hasSize(1);
            String id = ids.iterator().next();
            assertThat(turns.content(owner, id).path("question").asText()).isEqualTo(request.question());
            assertThat(db.queryForObject("select row_to_json(t)::text from den.den_managed_turn t where id=?", String.class, id))
                    .doesNotContain(request.question(), "差旅报销");
            assertThatThrownBy(() -> turns.accept(owner, submit("另一内容", null)))
                    .isInstanceOfSatisfying(DenApiException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(409));
            for (var wrong : List.of(new Owner(f.org(), f.other(), "workspace", "conversation"),
                    new Owner(f.org(), f.employee(), "another", "conversation"),
                    new Owner(f.org(), f.employee(), "workspace", "another"))) {
                assertThatThrownBy(() -> turns.content(wrong, id)).isInstanceOf(DenApiException.class);
            }
            assertThatThrownBy(() -> turns.accept(owner, submit("伪造", "trn_missing"))).isInstanceOf(DenApiException.class);
            db.update("update den.den_organization_member set joined_at=joined_at+interval '1 second' where organization_id=? and user_id=?",
                    f.org(), f.employee());
            assertThatThrownBy(() -> turns.content(owner, id)).isInstanceOf(DenApiException.class);
        } finally { pool.shutdownNow(); }
    }

    /** 事务失败不留下受理记录；主动删除、超时都不等待下一次读取才清理。 */
    @Test
    void failsClosedAndPurges() {
        var request = submit("清除样本", null);
        policy.setDays(Map.of());
        assertThatThrownBy(() -> turns.accept(owner, request)).isInstanceOf(DenApiException.class);
        policy.setDays(Map.of(f.org(), 1));
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
            db.execute("SET TRANSACTION READ ONLY");
            turns.accept(owner, request);
        })).isInstanceOf(org.springframework.dao.DataAccessException.class);
        transactions.executeWithoutResult(tx -> {
            turns.accept(owner, request);
            tx.setRollbackOnly();
        });
        assertThat(db.queryForObject("select count(*) from den.den_managed_turn where organization_id=?", Integer.class, f.org())).isZero();
        var id = turns.accept(owner, request).id();
        turns.erase(owner, id);
        assertThatThrownBy(() -> turns.content(owner, id)).isInstanceOf(DenApiException.class);
        assertThatThrownBy(() -> turns.accept(owner, request)).isInstanceOf(DenApiException.class);
        var another = new Owner(f.org(), f.employee(), "workspace2", "conversation");
        String expired = turns.accept(another, request).id();
        db.update("update den.den_managed_turn set expires_at=now()-interval '1 second' where id=?", expired);
        assertThatThrownBy(() -> turns.content(another, expired))
                .isInstanceOfSatisfying(DenApiException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(410));
        turns.purgeExpired();
        assertThat(db.queryForObject("select count(*) from den.den_managed_turn where organization_id=? and state='purged' and content_enc is null",
                Integer.class, f.org())).isEqualTo(2);
    }
}
