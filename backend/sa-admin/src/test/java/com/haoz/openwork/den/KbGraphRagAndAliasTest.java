package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.bi.service.BiQueryService;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbGraphMetricService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbRetrievalService;
import com.haoz.openwork.den.module.kb.service.KbScope;
import com.haoz.openwork.den.module.kb.store.KbGraphStore;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V2.2 GraphRAG 2 跳子图三路融合检索、权限隔离与指标同义词别名匹配回归测试。
 *
 * @author haoz
 * @date 2026-12-16
 */
@SpringBootTest(classes = AdminApplication.class)
@Transactional
class KbGraphRagAndAliasTest {

    @Autowired private DenOrganizationService orgs;

    @Autowired
    private KbBaseService kbBaseService;

    @Autowired
    private KbBaseDao kbBaseDao;

    @Autowired
    private KbIngestionService ingestionService;

    @Autowired
    private KbGraphStore graphStore;

    @Autowired
    private KbGraphMetricService graphMetricService;

    @Autowired
    private KbRetrievalService retrievalService;

    @Autowired
    private BiQueryService biQueryService;

    @Value("${spring.datasource.url}")
    private String pgUrl;

    @Value("${spring.datasource.username}")
    private String pgUser;

    @Value("${spring.datasource.password}")
    private String pgPassword;

    @Test
    @SuppressWarnings("unchecked")
    void graphRag_threeWayFusionRecallsLinkedDoc_andEnforcesPermission() {
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 10);
        String password = java.util.UUID.randomUUID().toString();
        String orgId = orgs.createOrganization("graph-" + suffix, "图谱测试组织", 5,
                "graph-" + suffix + "@example.test", "负责人", password, 1L).getId();
        String allowed = orgs.acceptInvite(orgs.inviteMember(orgId, "a-" + suffix + "@example.test",
                "member", "fixture"), "有权员工", password).getUserId();
        String denied = orgs.acceptInvite(orgs.inviteMember(orgId, "b-" + suffix + "@example.test",
                "member", "fixture"), "无权员工", password).getUserId();
        Map<String, Object> kb = kbBaseService.createKb(orgId, Map.of(
                "name", "V22图谱融合测试库",
                "visibility", "restricted",
                "memberIds", List.of(allowed)
        ), "admin:1", "测试管理员");
        Long kbId = Long.parseLong(String.valueOf(kb.get("id")));

        // 上传两份跨文档关联内容：Doc B 故意不出现“出差/住宿”字样，验证纯靠图谱 2 跳把 Doc B 召回
        Map<String, Object> docA = ingestionService.uploadAndProcessDocument(
                orgId, kbId, "差旅报销制度.md",
                "# 差旅住宿\n一线城市出差住宿上限为 600 元每晚，发票细则见附件。".getBytes(StandardCharsets.UTF_8),
                "direct", 400, 50, null, true, "admin:1", "测试管理员");
        Map<String, Object> docB = ingestionService.uploadAndProcessDocument(
                orgId, kbId, "发票审核细则.md",
                "# 专票要求\n必须开具增值税专用发票，抬头填写公司全称与税号，附酒店水单。".getBytes(StandardCharsets.UTF_8),
                "direct", 400, 50, null, true, "admin:1", "测试管理员");
        Long docAId = Long.parseLong(String.valueOf(docA.get("id")));
        Long docBId = Long.parseLong(String.valueOf(docB.get("id")));

        // 构造 2 跳图谱：DocA(L2) --defines--> 住宿标准(L3) --relates_to--> DocB(L2)
        Long nodeA = graphStore.upsertNode(orgId, kbId, 2, "document", "差旅报销制度.md", "差旅制度", String.valueOf(docAId), "admin:1");
        Long nodeMetric = graphStore.upsertNode(orgId, kbId, 3, "metric_entity", "出差住宿标准", "一线城市 600 元/晚", null, "admin:1");
        Long nodeB = graphStore.upsertNode(orgId, kbId, 2, "document", "发票审核细则.md", "专票要求", String.valueOf(docBId), "admin:1");
        graphStore.upsertEdge(orgId, kbId, nodeA, nodeMetric, "defines", "定义住宿标准", BigDecimal.ONE, "admin:1");
        graphStore.upsertEdge(orgId, kbId, nodeMetric, nodeB, "relates_to", "关联发票要求", BigDecimal.ONE, "admin:1");

        KbBaseEntity kbEntity = kbBaseDao.selectById(kbId);
        kbEntity.setGraphStatus("ready");
        kbBaseDao.updateById(kbEntity);

        // 1. 有权限成员检索“出差住宿标准”：GraphRAG 应召回 DocB 并返回可读关联路径
        Map<String, Object> allowedRes = retrievalService.searchForMember(
                orgId, allowed, "member", "出差住宿标准", List.of(kbId), 5, false);
        assertThat(allowedRes.get("graphEnhanced")).isEqualTo(true);
        List<String> graphPaths = (List<String>) allowedRes.get("graphPaths");
        assertThat(graphPaths).isNotEmpty();
        List<Map<String, Object>> hits = (List<Map<String, Object>>) allowedRes.get("hits");
        assertThat(hits.stream().map(h -> String.valueOf(h.get("fileName"))).toList())
                .contains("发票审核细则.md");

        var selected = retrievalService.search(orgId, allowed, "出差住宿标准",
                new KbScope("documents", List.of(kbId), List.of(docAId)), 5, false, null);
        assertThat((List<?>) selected.get("graphPaths")).isEmpty();
        assertThat(selected.toString()).doesNotContain("发票审核细则.md");
        assertThatThrownBy(() -> retrievalService.searchForMember(
                orgId, denied, "member", "出差住宿标准", List.of(kbId), 5, false))
                .isInstanceOfSatisfying(DenApiException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(404));
    }

    @Test
    @SuppressWarnings("unchecked")
    void metricAlias_matchesColloquialNameInChatBi() {
        String orgId = "org_v22_alias_" + System.currentTimeMillis();
        Map<String, Object> metric = graphMetricService.createMetric(orgId, Map.of(
                "name", "净销售额",
                "code", "net_sales_amount",
                "aliases", List.of("GMV", "有效营收"),
                "definition", "已完成订单实付金额扣除退货金额",
                "formulaExpr", "SUM(amount - refund_amount)",
                "tableName", "knowledge.kb_base",
                "status", "approved"
        ), "admin:1", "测试管理员");
        assertThat((List<String>) metric.get("aliases")).containsExactly("GMV", "有效营收");

        Map<String, Object> ds = biQueryService.createDatasource(orgId, Map.of(
                "name", "V22别名测试库",
                "dbType", "postgresql",
                "jdbcUrl", pgUrl,
                "username", pgUser,
                "password", pgPassword
        ), "admin:1", "测试管理员");
        Long dsId = Long.parseLong(String.valueOf(ds.get("id")));
        biQueryService.updateAllowedTables(orgId, dsId, List.of("kb_base"), "admin:1", "测试管理员");

        Map<String, Object> res = biQueryService.askNaturalLanguage(
                orgId, dsId, "统计今年华东区 GMV 排名前 5", List.of(), "admin:1");
        List<Map<String, Object>> matchedMetrics = (List<Map<String, Object>>) res.get("matchedMetrics");
        assertThat(matchedMetrics).hasSize(1);
        assertThat(matchedMetrics.get(0).get("name")).isEqualTo("净销售额");
        assertThat(matchedMetrics.get(0).get("matchedAlias")).isEqualTo("GMV");
    }
}
