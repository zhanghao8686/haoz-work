package com.haoz.openwork.den;

import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbGraphMetricService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 T4.1 4 层语义图谱抽取、上下文归一化去重、PG WITH RECURSIVE 3~4 跳子图查询、指标审校绑定 L4 及文档删除联动 stale。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class)
class KbGraphAndMetricTest {
    @Autowired private com.haoz.openwork.den.module.org.service.DenOrganizationService orgs;

    @Autowired
    private KbBaseService kbBaseService;

    @Autowired
    private KbIngestionService kbIngestionService;

    @Autowired
    private KbGraphMetricService graphMetricService;

    @Test
    @SuppressWarnings("unchecked")
    void shouldExtract4LayerGraphTraverseWithRecursiveCteAndMarkStaleOnDocDelete() {
        String orgId = ManagedKnowledgeFixture.organization(orgs);
        String adminId = UlidGenerator.nextId("usr_g");

        Map<String, Object> kb = kbBaseService.createKb(orgId, Map.of(
                "name", "销售经营口径库",
                "visibility", "all_members"), adminId, "Admin");
        Long kbId = Long.parseLong(String.valueOf(kb.get("id")));

        try {
            Map<String, Object> doc = kbIngestionService.uploadAndProcessDocument(
                    orgId, kbId, "sales_metrics.md",
                    ("# 销售业绩核算口径\n"
                            + "华东区净销售额等于订单实付金额减去已审批退货金额。\n"
                            + "新客转化率按月统计，分母为当月线索数，分子为首单成交客户数。").getBytes(StandardCharsets.UTF_8),
                    "direct", 400, 50, null, false, adminId, "Admin");
            Long docId = Long.parseLong(String.valueOf(doc.get("id")));

            // 1. 首次一键抽取图谱与候选指标
            Map<String, Object> first = graphMetricService.extractGraphAndMetrics(orgId, kbId, adminId, "Admin");
            assertEquals("ready", first.get("graphStatus"));
            int nodeCount1 = ((Number) first.get("nodeCount")).intValue();
            assertTrue(nodeCount1 >= 3, "至少应包含 L1 业务域、L2 文档、L3 指标节点");

            // 2. 再次抽取验证归一化幂等（节点数不膨胀）
            Map<String, Object> second = graphMetricService.extractGraphAndMetrics(orgId, kbId, adminId, "Admin");
            assertEquals(nodeCount1, ((Number) second.get("nodeCount")).intValue());

            // 3. 审核候选指标并绑定物理表 -> 自动生成 L4 table_column 节点
            List<Map<String, Object>> metrics = graphMetricService.listMetrics(orgId, kbId, "draft", null);
            assertFalse(metrics.isEmpty(), "应至少提炼出 1 条待审核候选指标");
            Long metricId = Long.parseLong(String.valueOf(metrics.get(0).get("id")));
            String metricNo = String.valueOf(metrics.get(0).get("metricNo"));
            assertTrue(metricNo.startsWith("MTR"), "指标编号应由发号器生成 MTR 前缀");

            Map<String, Object> approved = graphMetricService.updateMetric(orgId, metricId, Map.of(
                    "formulaExpr", "SUM(pay_amount - refund_amount)",
                    "tableName", "dws_sales_order_day",
                    "status", "approved"), adminId, "Admin");
            assertEquals("approved", approved.get("status"));

            // 4. PG WITH RECURSIVE 4 跳子图检索：从 L4 表名出发应能遍历到 L3/L2/L1
            Map<String, Object> sub = graphMetricService.getGraph(orgId, kbId, "dws_sales_order_day", 4);
            List<Map<String, Object>> subNodes = (List<Map<String, Object>>) sub.get("nodes");
            assertTrue(subNodes.stream().anyMatch(n -> Integer.valueOf(4).equals(n.get("layer"))), "子图应含 L4 表节点");
            assertTrue(subNodes.stream().anyMatch(n -> Integer.valueOf(3).equals(n.get("layer"))), "子图应含 L3 指标节点");
            assertTrue(subNodes.stream().anyMatch(n -> Integer.valueOf(2).equals(n.get("layer"))), "子图应含 L2 文档节点");
            assertTrue(subNodes.stream().anyMatch(n -> Integer.valueOf(1).equals(n.get("layer"))), "子图应含 L1 业务域节点");

            // 5. 删除文档 -> 联动清理 L2 节点并把图谱状态标为 stale
            kbIngestionService.deleteDocument(orgId, kbId, docId, adminId, "Admin");
            Map<String, Object> afterDelete = graphMetricService.getGraph(orgId, kbId, null, null);
            assertEquals("stale", afterDelete.get("graphStatus"), "删文档后图谱状态应标为 stale");
            List<Map<String, Object>> remainingNodes = (List<Map<String, Object>>) afterDelete.get("nodes");
            assertTrue(remainingNodes.stream().noneMatch(n ->
                    Integer.valueOf(2).equals(n.get("layer")) && String.valueOf(docId).equals(n.get("refId"))),
                    "删文档后对应 L2 文档节点应自动清理");
        } finally {
            kbBaseService.deleteKb(orgId, kbId, adminId, "Admin");
        }
    }
}
