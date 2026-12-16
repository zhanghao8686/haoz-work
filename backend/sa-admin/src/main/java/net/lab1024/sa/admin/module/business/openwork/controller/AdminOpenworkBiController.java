package net.lab1024.sa.admin.module.business.openwork.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.haoz.openwork.den.module.bi.service.BiGoldenSqlService;
import com.haoz.openwork.den.module.bi.service.BiQueryService;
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
 * 企业运营后台：只读数据源管理与受控智能问数（ChatBI）接口。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Tag(name = "OpenWork 运营后台-智能问数 ChatBI")
@RestController
@RequestMapping("/admin/openwork/den/org/{orgId}/bi")
@RequiredArgsConstructor
public class AdminOpenworkBiController {

    private final BiQueryService biQueryService;
    private final BiGoldenSqlService goldenSqlService;

    @Operation(summary = "查询只读业务数据源列表（密码脱敏）")
    @GetMapping("/datasources")
    @SaCheckPermission("openwork:bi:query")
    public ResponseDTO<List<Map<String, Object>>> listDatasources(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(biQueryService.listDatasources(orgId));
    }

    @Operation(summary = "新建只读业务数据源（AES-256-GCM 加密存储密码）")
    @PostMapping("/datasources")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<Map<String, Object>> createDatasource(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(biQueryService.createDatasource(orgId, body, currentActorId(), currentActorName()));
    }

    @Operation(summary = "更新只读业务数据源")
    @PostMapping("/datasources/{dsId}/update")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<Map<String, Object>> updateDatasource(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(biQueryService.updateDatasource(orgId, dsId, body, currentActorId(), currentActorName()));
    }

    @Operation(summary = "删除只读业务数据源")
    @PostMapping("/datasources/{dsId}/delete")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<String> deleteDatasource(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId) {
        biQueryService.deleteDatasource(orgId, dsId, currentActorId(), currentActorName());
        return ResponseDTO.ok();
    }

    @Operation(summary = "同步数据源表结构快照（含安全枚举采样）")
    @PostMapping("/datasources/{dsId}/sync-schema")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<Map<String, Object>> syncSchema(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId) {
        return ResponseDTO.ok(biQueryService.syncSchema(orgId, dsId));
    }

    @Operation(summary = "配置数据源允许问数的白名单表并刷新枚举样本")
    @PostMapping("/datasources/{dsId}/allowed-tables")
    @SaCheckPermission("openwork:bi:manage")
    @SuppressWarnings("unchecked")
    public ResponseDTO<Map<String, Object>> updateAllowedTables(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId,
            @RequestBody Map<String, Object> body) {
        List<String> allowedTables = body.get("allowedTables") instanceof List<?> raw
                ? raw.stream().map(String::valueOf).toList()
                : List.of();
        return ResponseDTO.ok(biQueryService.updateAllowedTables(orgId, dsId, allowedTables, currentActorId(), currentActorName()));
    }

    @Operation(summary = "配置数据源 PII 敏感脱敏列规则")
    @PostMapping("/datasources/{dsId}/sensitive-columns")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<Map<String, Object>> updateSensitiveColumns(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId,
            @RequestBody Map<String, Object> body) {
        List<String> sensitiveColumns = body.get("sensitiveColumns") instanceof List<?> raw
                ? raw.stream().map(String::valueOf).toList()
                : List.of();
        return ResponseDTO.ok(biQueryService.updateSensitiveColumns(orgId, dsId, sensitiveColumns, currentActorId(), currentActorName()));
    }

    @Operation(summary = "自然语言智能问数（支持多轮上下文、白名单表校验与自动图表推荐）")
    @PostMapping("/query")
    @SaCheckPermission("openwork:bi:query")
    @SuppressWarnings("unchecked")
    public ResponseDTO<Map<String, Object>> query(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body) {
        Long dsId = Long.parseLong(String.valueOf(body.get("datasourceId")));
        String question = body.get("question") == null ? "" : String.valueOf(body.get("question"));
        List<Map<String, Object>> history = body.get("history") instanceof List<?> list
                ? (List<Map<String, Object>>) list
                : List.of();
        return ResponseDTO.ok(biQueryService.askNaturalLanguage(orgId, dsId, question, history, currentActorId()));
    }

    @Operation(summary = "手工微调只读 SQL 后重跑（强制过 AST 只读校验）")
    @PostMapping("/execute-sql")
    @SaCheckPermission("openwork:bi:query")
    public ResponseDTO<Map<String, Object>> executeSql(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body) {
        Long dsId = Long.parseLong(String.valueOf(body.get("datasourceId")));
        String sql = body.get("sql") == null ? "" : String.valueOf(body.get("sql"));
        String question = body.get("question") == null ? null : String.valueOf(body.get("question"));
        return ResponseDTO.ok(biQueryService.executeManualSql(orgId, dsId, sql, question, currentActorId()));
    }

    @Operation(summary = "查询问数审计历史")
    @GetMapping("/logs")
    @SaCheckPermission("openwork:bi:query")
    public ResponseDTO<List<Map<String, Object>>> listLogs(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        return ResponseDTO.ok(biQueryService.listQueryLogs(orgId, limit));
    }

    @Operation(summary = "查询指定数据源的黄金 SQL 示例库")
    @GetMapping("/datasources/{dsId}/golden-sql")
    @SaCheckPermission("openwork:bi:query")
    public ResponseDTO<List<Map<String, Object>>> listGoldenSql(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ResponseDTO.ok(goldenSqlService.listGoldenSql(orgId, dsId, keyword));
    }

    @Operation(summary = "新增或一键收藏黄金 SQL（强制过只读/白名单/绝密列护栏）")
    @PostMapping("/datasources/{dsId}/golden-sql")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<Map<String, Object>> createGoldenSql(
            @PathVariable("orgId") String orgId,
            @PathVariable("dsId") Long dsId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(goldenSqlService.createGoldenSql(orgId, dsId, body, currentActorId(), currentActorName()));
    }

    @Operation(summary = "更新黄金 SQL 示例")
    @PostMapping("/golden-sql/{id}/update")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<Map<String, Object>> updateGoldenSql(
            @PathVariable("orgId") String orgId,
            @PathVariable("id") Long id,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(goldenSqlService.updateGoldenSql(orgId, id, body, currentActorId(), currentActorName()));
    }

    @Operation(summary = "删除黄金 SQL 示例")
    @PostMapping("/golden-sql/{id}/delete")
    @SaCheckPermission("openwork:bi:manage")
    public ResponseDTO<String> deleteGoldenSql(
            @PathVariable("orgId") String orgId,
            @PathVariable("id") Long id) {
        goldenSqlService.deleteGoldenSql(orgId, id, currentActorId(), currentActorName());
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
