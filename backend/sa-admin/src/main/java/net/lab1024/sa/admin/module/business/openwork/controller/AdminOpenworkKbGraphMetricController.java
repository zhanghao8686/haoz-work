package net.lab1024.sa.admin.module.business.openwork.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.haoz.openwork.den.module.kb.service.KbGraphMetricService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 企业运营后台：4 层语义图谱与企业指标库治理接口。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Tag(name = "OpenWork 运营后台-图谱与指标中心")
@RestController
@RequestMapping("/admin/openwork/den/org/{orgId}")
@RequiredArgsConstructor
public class AdminOpenworkKbGraphMetricController {

    private final KbGraphMetricService graphMetricService;

    @Operation(summary = "查询知识库 4 层语义图谱（支持按关键词 3~4 跳递归子图检索）")
    @GetMapping("/kb-graph/{kbId}")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> getGraph(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "maxHops", required = false) Integer maxHops) {
        return ResponseDTO.ok(graphMetricService.getGraph(orgId, kbId, keyword, maxHops));
    }

    @Operation(summary = "一键抽取 4 层语义图谱并提炼候选业务指标")
    @PostMapping("/kb-graph/{kbId}/extract")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> extractGraph(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId) {
        return ResponseDTO.ok(graphMetricService.extractGraphAndMetrics(orgId, kbId, currentActorId(), currentActorName()));
    }

    @Operation(summary = "人工新增图谱节点")
    @PostMapping("/kb-graph/{kbId}/nodes")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> createNode(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(graphMetricService.createManualNode(orgId, kbId, body, currentActorId()));
    }

    @Operation(summary = "删除图谱节点")
    @PostMapping("/kb-graph/{kbId}/nodes/{nodeId}/delete")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteNode(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("nodeId") Long nodeId) {
        graphMetricService.deleteNode(orgId, kbId, nodeId);
        return ResponseDTO.ok();
    }

    @Operation(summary = "人工新增图谱关系边")
    @PostMapping("/kb-graph/{kbId}/edges")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> createEdge(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(graphMetricService.createManualEdge(orgId, kbId, body, currentActorId()));
    }

    @Operation(summary = "删除图谱关系边")
    @PostMapping("/kb-graph/{kbId}/edges/{edgeId}/delete")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteEdge(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("edgeId") Long edgeId) {
        graphMetricService.deleteEdge(orgId, kbId, edgeId);
        return ResponseDTO.ok();
    }

    @Operation(summary = "查询企业指标列表")
    @GetMapping("/kb-metrics")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<List<Map<String, Object>>> listMetrics(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "kbId", required = false) Long kbId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ResponseDTO.ok(graphMetricService.listMetrics(orgId, kbId, status, keyword));
    }

    @Operation(summary = "手工新增企业指标")
    @PostMapping("/kb-metrics")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> createMetric(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(graphMetricService.createMetric(orgId, body, currentActorId(), currentActorName()));
    }

    @Operation(summary = "更新指标口径与绑定物理表字段")
    @PostMapping("/kb-metrics/{metricId}/update")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> updateMetric(
            @PathVariable("orgId") String orgId,
            @PathVariable("metricId") Long metricId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(graphMetricService.updateMetric(orgId, metricId, body, currentActorId(), currentActorName()));
    }

    @Operation(summary = "审校指标状态（approved 生效 / draft 草稿 / archived 归档）")
    @PostMapping("/kb-metrics/{metricId}/status")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> updateMetricStatus(
            @PathVariable("orgId") String orgId,
            @PathVariable("metricId") Long metricId,
            @RequestBody Map<String, Object> body) {
        String status = body.get("status") == null ? "approved" : String.valueOf(body.get("status"));
        return ResponseDTO.ok(graphMetricService.updateMetricStatus(orgId, metricId, status, currentActorId(), currentActorName()));
    }

    @Operation(summary = "逻辑删除指标")
    @PostMapping("/kb-metrics/{metricId}/delete")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteMetric(
            @PathVariable("orgId") String orgId,
            @PathVariable("metricId") Long metricId) {
        graphMetricService.deleteMetric(orgId, metricId, currentActorId(), currentActorName());
        return ResponseDTO.ok();
    }

    private String currentActorId() {
        Long id = SmartRequestUtil.getRequestUserId();
        return id != null ? "admin:" + id : "admin";
    }

    private String currentActorName() {
        var user = SmartRequestUtil.getRequestUser();
        return user != null && user.getUserName() != null ? user.getUserName() : "系统管理员";
    }
}
