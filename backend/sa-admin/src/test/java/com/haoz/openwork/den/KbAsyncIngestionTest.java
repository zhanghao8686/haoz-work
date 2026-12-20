package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbRetrievalService;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.store.KbDocumentStorage;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 T1.3 知识库异步线程池入库（提交即返回 queued，后台流转至 ready 且推进 totalChunks/processedChunks）。
 *
 * @author haoz
 * @date 2026-12-16
 */
@SpringBootTest(classes = AdminApplication.class)
class KbAsyncIngestionTest {
    @Autowired private com.haoz.openwork.den.module.org.service.DenOrganizationService orgs;

    @Autowired
    private KbBaseService kbBaseService;

    @Autowired
    private KbIngestionService ingestionService;
    @Autowired private TransactionTemplate tx;
    @Autowired private KbRetrievalService retrieval;
    @Autowired private KbDocumentDao docs;
    @Autowired private KbDocumentStorage storage;
    @Autowired private JdbcTemplate jdbc;

    /** 实际提交异步替换，等待独立线程完成。 */
    private long replace(String org, long kb, long old, long revision, String name, String text) {
        return Long.parseLong(ingestionService.submitDocumentAsync(org, kb, name, text.getBytes(StandardCharsets.UTF_8),
                "direct", 400, 0, null, false, "test", "负责人", old, revision).get("id").toString());
    }

    /** 只以持久化终态判定成功。 */
    private String awaitState(long id) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            var state = docs.selectById(id).getStatus();
            if (List.of("ready", "failed").contains(state)) return state;
            Thread.sleep(100);
        }
        throw new AssertionError("文档没有到达终态");
    }

    /** 不可解析替换、跨库、重复和并发均不能破坏有效版本。 */
    @Test
    void publishesExactlyOneReplacement() throws Exception {
        String org = ManagedKnowledgeFixture.organization(orgs);
        long kb = Long.parseLong(kbBaseService.createKb(org, Map.of("name", "替换"), "test", "负责人").get("id").toString());
        long other = Long.parseLong(kbBaseService.createKb(org, Map.of("name", "另库"), "test", "负责人").get("id").toString());
        try {
            long old = Long.parseLong(ingestionService.uploadAndProcessDocument(org, kb, "旧件.txt",
                    ManagedKnowledgeFixture.POLICY.getBytes(StandardCharsets.UTF_8), "direct", 400, 0, null,
                    false, "test", "负责人").get("id").toString());
            assertEquals("2", kbBaseService.revision(org, kb));
            assertThrows(DenApiException.class, () -> replace(org, kb, old, 1, "新.txt", "过期"));
            assertThrows(DenApiException.class, () -> replace(org, other, old, 1, "新.txt", "跨库"));
            assertThrows(DenApiException.class, () -> replace(org, kb, old, 2, "新.txt", ManagedKnowledgeFixture.POLICY));
            long broken = replace(org, kb, old, 2, "坏件.pdf", "%PDF-1.7\nbroken");
            assertEquals("failed", awaitState(broken));
            assertEquals("2", kbBaseService.revision(org, kb));
            assertTrue(retrieval.hitTestForAdmin(org, List.of(kb), "住宿", 5, "keyword").toString().contains("400 元"));
            var race = tx.execute(status -> {
                long first = replace(org, kb, old, 2, "修订一.txt", ManagedKnowledgeFixture.REPLACEMENT);
                long second = replace(org, kb, old, 2, "修订二.txt", ManagedKnowledgeFixture.REPLACEMENT + "\n核准");
                assertEquals("2", kbBaseService.revision(org, kb));
                assertEquals(String.valueOf(old), ingestionService.listDocuments(org, kb, null, "ready").get(0).get("id"));
                return List.of(first, second);
            });
            assertEquals(List.of("failed", "ready"), List.of(awaitState(race.get(0)), awaitState(race.get(1))).stream().sorted().toList());
            var active = ingestionService.listDocuments(org, kb, null, "ready");
            assertEquals(1, active.size());
            long winner = Long.parseLong(active.get(0).get("id").toString());
            assertTrue(race.contains(winner));
            assertEquals("3", kbBaseService.revision(org, kb));
            assertTrue(storage.source(docs.selectById(winner)).get(0).getContent().contains("450 元"));
            assertThrows(DenApiException.class, () -> storage.source(docs.selectById(old)));
            String result = retrieval.hitTestForAdmin(org, List.of(kb), "住宿", 5, "keyword").toString();
            assertTrue(result.contains("450 元") && !result.contains("400 元"));
            assertThrows(DenApiException.class, () -> ingestionService.retryDocument(org, kb, broken, "test", "负责人", 3L));
            tx.executeWithoutResult(status -> {
                jdbc.update("update knowledge.kb_document set status='indexing' where id=?", broken);
                ingestionService.recoverInterruptedDocuments();
                assertEquals("failed", docs.selectById(broken).getStatus());
                assertEquals("3", kbBaseService.revision(org, kb));
                status.setRollbackOnly();
            });
        } finally {
            kbBaseService.deleteKb(org, kb, "test", "负责人");
            kbBaseService.deleteKb(org, other, "test", "负责人");
        }
    }

    /** 即使旧客户端传覆盖标记，也不能替换相同指纹的有效件。 */
    @Test
    void mixedUploadsPreservePublishedCopy() {
        String org = ManagedKnowledgeFixture.organization(orgs);
        long kb = Long.parseLong(kbBaseService.createKb(org, Map.of("name", "混合上传"), "test", "负责人").get("id").toString());
        byte[] bytes = "第 4 条 住宿 400 元".getBytes(StandardCharsets.UTF_8);
        try {
            var good = ingestionService.uploadAndProcessDocument(org, kb, "制度.txt", bytes,
                    "direct", 400, 0, null, false, "test", "负责人");
            assertEquals("ready", good.get("status"));
            assertEquals(409, assertThrows(DenApiException.class, () -> ingestionService.submitDocumentAsync(
                    org, kb, "同名.txt", bytes, "qa", 400, 0, null, true, "test", "负责人")).getHttpStatus());
            assertThrows(DenApiException.class, () -> ingestionService.submitDocumentAsync(
                    org, kb, "损坏.pdf", bytes, "direct", 400, 0, null, false, "test", "负责人"));
            assertEquals(List.of(good.get("id")), ingestionService.listDocuments(org, kb, null, "ready")
                    .stream().map(d -> d.get("id")).toList());
        } finally {
            kbBaseService.deleteKb(org, kb, "test", "负责人");
        }
    }

    @Test
    void shouldReturnQueuedImmediatelyAndCompleteAsynchronouslyWithProgress() throws Exception {
        String orgId = ManagedKnowledgeFixture.organization(orgs);
        String adminId = UlidGenerator.nextId("usr_as");
        Map<String, Object> kb = kbBaseService.createKb(orgId, Map.of(
                "name", "异步入库测试库",
                "visibility", "all_members"), adminId, "Admin");
        Long kbId = Long.parseLong(String.valueOf(kb.get("id")));

        try {
            String csv = "产品型号,标准价\nA1-Pro,4800\nA2-Max,8600\n";
            Map<String, Object> submitted = ingestionService.submitDocumentAsync(
                    orgId, kbId, "price_list.csv", csv.getBytes(StandardCharsets.UTF_8),
                    "direct", 400, 50, null, false, adminId, "Admin");
            assertEquals("queued", submitted.get("status"), "异步提交应立即返回 queued 状态");

            // 轮询等待异步线程完成（最多 8 秒）
            Map<String, Object> latest = submitted;
            for (int i = 0; i < 40; i++) {
                List<Map<String, Object>> docs = ingestionService.listDocuments(orgId, kbId, null, null);
                if (!docs.isEmpty()) {
                    latest = docs.get(0);
                    if ("ready".equals(latest.get("status")) || "failed".equals(latest.get("status"))) {
                        break;
                    }
                }
                Thread.sleep(200);
            }
            assertEquals("ready", latest.get("status"), "后台线程应将文档推进至 ready");
            int total = ((Number) latest.get("totalChunks")).intValue();
            int processed = ((Number) latest.get("processedChunks")).intValue();
            assertTrue(total >= 1 && total == processed, "完成后 processedChunks 应等于 totalChunks");
        } finally {
            kbBaseService.deleteKb(orgId, kbId, adminId, "Admin");
        }
    }
}
