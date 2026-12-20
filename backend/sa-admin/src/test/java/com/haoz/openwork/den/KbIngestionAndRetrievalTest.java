package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbRetrievalService;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T2.2 / T2.3 知识库双模式入库、SHA-256 防重、手工补录 QA 与权限预过滤检索集成测试。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class)
class KbIngestionAndRetrievalTest {

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private KbBaseService kbBaseService;

    @Autowired
    private KbIngestionService ingestionService;

    @Autowired
    private KbRetrievalService retrievalService;

    @Test
    void shouldEnforcePermissionPrefilteringAndDeduplicationAndKeywordFallback() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        DenOrganizationEntity org = orgService.createOrganization(
                "kb-org-" + suffix, "KB Org " + suffix, 10, "kb-" + suffix + "@haoz.test", "KB Owner", "Pass123456!", 1L);

        String member = orgService.acceptInvite(orgService.inviteMember(org.getId(),
                "normal-" + suffix + "@example.test", "member", "test"), "员工", UUID.randomUUID().toString()).getUserId();
        // 1. 创建 1 个全员公开库 + 1 个仅管理员机密库
        Map<String, Object> publicKb = kbBaseService.createKb(org.getId(), Map.of(
                "name", "财务与报销制度库",
                "visibility", "all_members",
                "chunkSize", 300,
                "chunkOverlap", 40), "admin:1", "超级管理员");
        Long publicKbId = Long.parseLong(String.valueOf(publicKb.get("id")));
        assertTrue(String.valueOf(publicKb.get("kbNo")).startsWith("KB"));

        Map<String, Object> secretKb = kbBaseService.createKb(org.getId(), Map.of(
                "name", "管理层薪酬机密库",
                "visibility", "restricted",
                "roles", List.of("admin")), "admin:1", "超级管理员");
        Long secretKbId = Long.parseLong(String.valueOf(secretKb.get("id")));

        // 2. 纯内存预览与上传公开制度文档
        byte[] travelBytes = """
                # 差旅住宿标准
                北京、上海、广州、深圳属于一线城市，普通员工住宿报销上限为 600 元每晚，须开具增值税专用发票。
                """.getBytes(StandardCharsets.UTF_8);
        Map<String, Object> preview = kbBaseService.previewChunks(org.getId(), publicKbId, "travel.md", travelBytes, 300, 40, null);
        assertTrue(((Number) preview.get("totalChunks")).intValue() >= 1);

        Map<String, Object> doc = ingestionService.uploadAndProcessDocument(
                org.getId(), publicKbId, "travel.md", travelBytes, "direct", 300, 40, null, false, "admin:1", "超级管理员");
        assertEquals("ready", doc.get("status"));
        assertTrue(String.valueOf(doc.get("docNo")).startsWith("DOC"));

        // 3. SHA-256 重复上传拦截
        DenApiException dupEx = assertThrows(DenApiException.class, () -> ingestionService.uploadAndProcessDocument(
                org.getId(), publicKbId, "travel-copy.md", travelBytes, "direct", 300, 40, null, false, "admin:1", "超级管理员"));
        assertEquals(409, dupEx.getHttpStatus());

        // 4. 向机密库上传薪酬文档
        byte[] salaryBytes = "研发总监年薪带宽为 120 万至 180 万元，仅限管理层查阅。".getBytes(StandardCharsets.UTF_8);
        ingestionService.uploadAndProcessDocument(
                org.getId(), secretKbId, "salary.txt", salaryBytes, "direct", 300, 40, null, false, "admin:1", "超级管理员");

        // 5. 手工补录一条 QA 问答对
        Long docId = Long.parseLong(String.valueOf(doc.get("id")));
        Map<String, Object> manualQa = ingestionService.addManualChunk(org.getId(), publicKbId, docId, Map.of(
                "chunkType", "qa",
                "question", "发票抬头填错了怎么办？",
                "content", "联系财务部作废重开，抬头须填公司全称。"), "admin:1");
        assertNotNull(manualQa.get("id"));
        var original = ingestionService.listDocumentChunks(org.getId(), publicKbId, docId).get(0);
        long originalId = Long.parseLong(original.get("id").toString());
        var source = ingestionService.verifiedSource(org.getId(), publicKbId, docId, originalId, doc.get("docNo").toString());
        assertTrue(source.get("content").toString().contains("600 元"));
        assertTrue(source.get("locator").toString().contains("段"));
        assertFalse(source.containsKey("storagePath"));
        assertThrows(DenApiException.class, () -> ingestionService.verifiedSource(org.getId(), publicKbId,
                docId, originalId, "过期版本"));
        assertThrows(DenApiException.class, () -> ingestionService.verifiedSource(org.getId(), publicKbId,
                docId, Long.parseLong(manualQa.get("id").toString()), doc.get("docNo").toString()));

        // 6. 权限预过滤核心验证：普通 member 查「研发总监年薪」必须返回 0 条（严防越权）
        Map<String, Object> memberSecretSearch = retrievalService.searchForMember(
                org.getId(), member, "member", "研发总监年薪带宽", List.of(secretKbId), 5, false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> secretHits = (List<Map<String, Object>>) memberSecretSearch.get("hits");
        assertTrue(secretHits.isEmpty(), "普通成员绝对不能检索到无权访问的机密知识库");

        // 7. 普通 member 查「一线城市住宿报销」必须命中公开库，且走 keyword_only 优雅降级
        Map<String, Object> memberPublicSearch = retrievalService.searchForMember(
                org.getId(), member, "member", "一线城市住宿报销", null, 5, false);
        assertEquals("keyword_only", memberPublicSearch.get("retrievalMode"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> publicHits = (List<Map<String, Object>>) memberPublicSearch.get("hits");
        assertFalse(publicHits.isEmpty(), "普通成员应命中全员公开库分块");
        assertTrue(String.valueOf(publicHits.get(0).get("content")).contains("600 元"));

        // 8. 管理员后台命中测试可查到机密库
        Map<String, Object> adminHit = retrievalService.hitTestForAdmin(
                org.getId(), List.of(secretKbId), "研发总监年薪", 5, "hybrid");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> adminHits = (List<Map<String, Object>>) adminHit.get("hits");
        assertFalse(adminHits.isEmpty(), "管理员应能命中机密库");
    }
}
