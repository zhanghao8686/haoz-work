package net.lab1024.sa.admin.module.business.openwork.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.kb.service.KbRetrievalService;
import com.haoz.openwork.den.module.kb.service.KbScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.admin.module.business.openwork.interceptor.AdminOrgScopeInterceptor;
import net.lab1024.sa.base.common.code.UserErrorCode;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 企业运营后台：权限感知企业知识库、文档导入预览、分块微调与召回测试接口。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Tag(name = "OpenWork 运营后台-企业知识库")
@RestController
@RequestMapping("/admin/openwork/den/org/{orgId}/kbs")
@RequiredArgsConstructor
public class AdminOpenworkKbController {

    private final KbBaseService kbBaseService;
    private final KbIngestionService ingestionService;
    private final KbRetrievalService retrievalService;

    /** 版本冲突使用独立业务码，让后台保留草稿并提示刷新。 */
    @ExceptionHandler(DenApiException.class)
    public ResponseDTO<Void> handleKnowledgeError(DenApiException ex) {
        return "revision_conflict".equals(ex.getCode())
                ? ResponseDTO.error(UserErrorCode.KNOWLEDGE_REVISION_CONFLICT)
                : ResponseDTO.userErrorParam(ex.getMessage());
    }

    /** 无成员目录资格时，禁止尝试枚举用户 ID。 */
    private void checkDirectory(boolean directory, Map<String, Object> body) {
        if (!directory && (body.containsKey("userIds") || body.containsKey("memberIds"))) {
            throw DenApiException.forbidden("无权指定个人授权");
        }
    }

    /** 列表和保存响应应用相同的成员信息可见性。 */
    private Map<String, Object> project(Map<String, Object> kb, boolean directory) {
        if (!directory) {
            kb.remove("userIds");
            kb.remove("memberIds");
        }
        return kb;
    }

    @Operation(summary = "查询组织知识库列表")
    @GetMapping
    @SaCheckPermission("openwork:kb:query")
    public ResponseDTO<List<Map<String, Object>>> listKbs(
            @PathVariable("orgId") String orgId,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "visibility", required = false) String visibility) {
        return ResponseDTO.ok(kbBaseService.listKbsForAdmin(orgId, keyword, visibility).stream()
                .map(kb -> project(kb, directory)).toList());
    }

    @Operation(summary = "新建知识库")
    @PostMapping
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> createKb(
            @PathVariable("orgId") String orgId,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory,
            @RequestBody Map<String, Object> body) {
        checkDirectory(directory, body);
        return ResponseDTO.ok(project(kbBaseService.createKb(orgId, body, currentActorId(), currentActorName()), directory));
    }

    @Operation(summary = "更新知识库配置与权限")
    @PutMapping("/{kbId}")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> updateKb(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory,
            @RequestBody Map<String, Object> body) {
        checkDirectory(directory, body);
        return ResponseDTO.ok(project(kbBaseService.updateKb(orgId, kbId, body, currentActorId(), currentActorName()), directory));
    }

    @Operation(summary = "更新知识库配置与权限（POST 兼容）")
    @PostMapping("/{kbId}/update")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> updateKbPost(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory,
            @RequestBody Map<String, Object> body) {
        return updateKb(orgId, kbId, directory, body);
    }

    @Operation(summary = "删除知识库")
    @DeleteMapping("/{kbId}")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteKb(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "expectedRevision", required = false) String expectedRevision,
            @PathVariable("kbId") Long kbId) {
        kbBaseService.deleteAtRevision(orgId, kbId, expectedRevision, currentActorId(), currentActorName());
        return ResponseDTO.ok();
    }

    @Operation(summary = "删除知识库（POST 兼容）")
    @PostMapping("/{kbId}/delete")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteKbPost(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body,
            @PathVariable("kbId") Long kbId) {
        kbBaseService.deleteAtRevision(orgId, kbId, body.get("expectedRevision"), currentActorId(), currentActorName());
        return ResponseDTO.ok();
    }

    @Operation(summary = "查询知识库文档列表")
    @GetMapping("/{kbId}/documents")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<List<Map<String, Object>>> listDocuments(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "status", required = false) String status) {
        return ResponseDTO.ok(ingestionService.listDocuments(orgId, kbId, keyword, status));
    }

    @Operation(summary = "纯内存文档分块预览（不落库、不消耗向量额度）")
    @PostMapping(value = "/{kbId}/documents/preview-chunks", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> previewChunks(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "chunkSize", required = false) Integer chunkSize,
            @RequestParam(value = "chunkOverlap", required = false) Integer chunkOverlap,
            @RequestParam(value = "separator", required = false) String separator) throws IOException {
        return ResponseDTO.ok(kbBaseService.previewChunks(
                orgId, kbId, file.getOriginalFilename(), file.getBytes(), chunkSize, chunkOverlap, separator));
    }

    @Operation(summary = "上传并解析入库文档（同步，兼容旧调用）")
    @PostMapping(value = "/{kbId}/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> uploadDocument(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "processMode", defaultValue = "direct") String processMode,
            @RequestParam(value = "chunkSize", required = false) Integer chunkSize,
            @RequestParam(value = "chunkOverlap", required = false) Integer chunkOverlap,
            @RequestParam(value = "separator", required = false) String separator,
            @RequestParam(value = "overwrite", defaultValue = "false") boolean overwrite) throws IOException {
        return ResponseDTO.ok(ingestionService.uploadAndProcessDocument(
                orgId, kbId, file.getOriginalFilename(), file.getBytes(),
                processMode, chunkSize, chunkOverlap, separator, overwrite,
                currentActorId(), currentActorName()));
    }

    @Operation(summary = "单文件异步上传入库（立即返回 queued，后台线程池解析）")
    @PostMapping(value = "/{kbId}/documents/upload-async", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> uploadDocumentAsync(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam(value = "replacesDocumentId", required = false) Long replacesDocumentId,
            @RequestParam(value = "expectedRevision", required = false) Long expectedRevision,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "processMode", defaultValue = "direct") String processMode,
            @RequestParam(value = "chunkSize", required = false) Integer chunkSize,
            @RequestParam(value = "chunkOverlap", required = false) Integer chunkOverlap,
            @RequestParam(value = "separator", required = false) String separator,
            @RequestParam(value = "overwrite", defaultValue = "false") boolean overwrite) throws IOException {
        return ResponseDTO.ok(ingestionService.submitDocumentAsync(
                orgId, kbId, file.getOriginalFilename(), file.getBytes(),
                processMode, chunkSize, chunkOverlap, separator, overwrite,
                currentActorId(), currentActorName(), replacesDocumentId, expectedRevision));
    }

    @Operation(summary = "多文件批量异步上传入库（单批最多 10 个文件）")
    @PostMapping(value = "/{kbId}/documents/upload-batch", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> uploadDocumentsBatch(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam("files") MultipartFile[] files,
            @RequestParam(value = "processMode", defaultValue = "direct") String processMode,
            @RequestParam(value = "chunkSize", required = false) Integer chunkSize,
            @RequestParam(value = "chunkOverlap", required = false) Integer chunkOverlap,
            @RequestParam(value = "separator", required = false) String separator,
            @RequestParam(value = "overwrite", defaultValue = "false") boolean overwrite) {
        if (files == null || files.length == 0) {
            return ResponseDTO.userErrorParam("请至少选择 1 个文件");
        }
        if (files.length > 10) {
            return ResponseDTO.userErrorParam("单次批量上传最多支持 10 个文件");
        }
        java.util.List<Map<String, Object>> accepted = new java.util.ArrayList<>();
        java.util.List<Map<String, Object>> skipped = new java.util.ArrayList<>();
        for (MultipartFile f : files) {
            String name = f.getOriginalFilename();
            try {
                accepted.add(ingestionService.submitDocumentAsync(
                        orgId, kbId, name, f.getBytes(),
                        processMode, chunkSize, chunkOverlap, separator, overwrite,
                        currentActorId(), currentActorName()));
            } catch (Exception ex) {
                skipped.add(Map.of("fileName", name != null && !name.contains("/") && !name.contains("\\") ? name : "未命名",
                        "reason", ex instanceof com.haoz.openwork.common.exception.DenApiException ? ex.getMessage() : "提交失败"));
            }
        }
        return ResponseDTO.ok(Map.of(
                "acceptedCount", accepted.size(),
                "skippedCount", skipped.size(),
                "accepted", accepted,
                "skipped", skipped));
    }

    @Operation(summary = "异常文档一键重试")
    @PostMapping("/{kbId}/documents/{docId}/retry")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> retryDocument(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @RequestParam(value = "expectedRevision", required = false) Long expectedRevision,
            @PathVariable("docId") Long docId) {
        return ResponseDTO.ok(ingestionService.retryDocument(orgId, kbId, docId, currentActorId(), currentActorName(), expectedRevision));
    }

    @Operation(summary = "删除文档")
    @PostMapping("/{kbId}/documents/{docId}/delete")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteDocument(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("docId") Long docId) {
        ingestionService.deleteDocument(orgId, kbId, docId, currentActorId(), currentActorName());
        return ResponseDTO.ok();
    }

    @Operation(summary = "按分块和指定版本核对原件片段")
    @GetMapping("/{kbId}/documents/{docId}/source")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> source(@PathVariable("orgId") String orgId, @PathVariable("kbId") Long kbId,
            @PathVariable("docId") Long docId, @RequestParam("chunkId") Long chunkId,
            @RequestParam("sourceVersion") String version, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ResponseDTO.ok(ingestionService.verifiedSource(orgId, kbId, docId, chunkId, version));
    }

    @Operation(summary = "查看文档分块列表")
    @GetMapping("/{kbId}/documents/{docId}/chunks")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<List<Map<String, Object>>> listChunks(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("docId") Long docId) {
        return ResponseDTO.ok(ingestionService.listDocumentChunks(orgId, kbId, docId));
    }

    @Operation(summary = "手工补录单条分块或 QA")
    @PostMapping("/{kbId}/documents/{docId}/chunks")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> addManualChunk(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("docId") Long docId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(ingestionService.addManualChunk(orgId, kbId, docId, body, currentActorId()));
    }

    @Operation(summary = "编辑单条分块或切换启停")
    @PostMapping("/{kbId}/chunks/{chunkId}/update")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> updateChunk(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("chunkId") Long chunkId,
            @RequestBody Map<String, Object> body) {
        return ResponseDTO.ok(ingestionService.updateChunk(orgId, kbId, chunkId, body, currentActorId()));
    }

    @Operation(summary = "删除单条分块")
    @PostMapping("/{kbId}/chunks/{chunkId}/delete")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<String> deleteChunk(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId,
            @PathVariable("chunkId") Long chunkId) {
        ingestionService.deleteChunk(orgId, kbId, chunkId, currentActorId());
        return ResponseDTO.ok();
    }

    @Operation(summary = "一键重建知识库向量")
    @PostMapping("/{kbId}/reindex")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> reindexKb(
            @PathVariable("orgId") String orgId,
            @PathVariable("kbId") Long kbId) {
        return ResponseDTO.ok(ingestionService.reindexKb(orgId, kbId, currentActorId()));
    }

    @Operation(summary = "后台召回命中测试")
    @PostMapping("/hit-test")
    @SaCheckPermission("openwork:kb:manage")
    public ResponseDTO<Map<String, Object>> hitTest(
            @PathVariable("orgId") String orgId,
            @RequestBody Map<String, Object> body) {
        if (!Set.of("query", "topK", "mode", "kbIds").containsAll(body.keySet())
                || !(body.get("query") instanceof String query) || query.isBlank() || query.length() > 6000
                || !(body.getOrDefault("mode", "hybrid") instanceof String mode)
                || !Set.of("hybrid", "keyword", "vector").contains(mode)) {
            throw DenApiException.badRequest("invalid_query", "请核对检索词和检索模式");
        }
        var ids = KbScope.parse(body).kbIds();
        if (ids.size() != 1) throw DenApiException.badRequest("invalid_scope", "请选择一个测试库");
        String operator = currentActorId();
        if (!operator.matches("admin:[0-9]+")) throw DenApiException.forbidden("无法确认操作人");
        long kb = ids.get(0);
        String revision = kbBaseService.revision(orgId, kb);
        var result = retrievalService.hitTestForAdmin(orgId, ids, query, KbScope.topK(body), mode, operator);
        if (!revision.equals(kbBaseService.revision(orgId, kb))) {
            throw DenApiException.conflict("revision_conflict", "资料已更新，请重新检索");
        }
        result.put("operator", operator);
        result.put("kbId", Long.toString(kb));
        result.put("revision", revision);
        return ResponseDTO.ok(result);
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
