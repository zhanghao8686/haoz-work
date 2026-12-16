package com.haoz.openwork.den;

import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 T1.3 知识库异步线程池入库（提交即返回 queued，后台流转至 ready 且推进 totalChunks/processedChunks）。
 *
 * @author haoz
 * @date 2026-12-16
 */
@SpringBootTest(classes = AdminApplication.class)
class KbAsyncIngestionTest {

    @Autowired
    private KbBaseService kbBaseService;

    @Autowired
    private KbIngestionService ingestionService;

    @Test
    void shouldReturnQueuedImmediatelyAndCompleteAsynchronouslyWithProgress() throws Exception {
        String orgId = UlidGenerator.nextId("org_as");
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
