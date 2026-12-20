package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.config.KbAsyncConfig;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
import com.haoz.openwork.den.module.kb.store.KbVectorStore;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.lab1024.sa.base.module.support.serialnumber.constant.SerialNumberIdEnum;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

/**
 * 知识库文档上传、SHA-256 防重、Direct/QA 双模式解析入库、分块微调与向量重建服务。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbIngestionService {

    public static final long MAX_FILE_BYTES = 20L * 1024 * 1024;

    private final KbBaseService kbBaseService;
    private final KbBaseDao kbBaseDao;
    private final KbDocumentDao documentDao;
    private final KbChunkDao chunkDao;
    private final KbDocumentParser documentParser;
    private final KbEmbeddingClient embeddingClient;
    private final KbVectorStore vectorStore;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    @Qualifier(KbAsyncConfig.KB_INGESTION_EXECUTOR)
    private final Executor kbIngestionExecutor;

    @Value("${openwork.kb.storage-dir:${java.io.tmpdir}/haoz-work-kb-files}")
    private String storageDir;

    /**
     * 服务启动时自动恢复上次异常中断遗留在 queued/parsing/indexing 状态的文档，标记为 failed 供管理员一键重试。
     */
    @PostConstruct
    public void recoverInterruptedDocuments() {
        try {
            int updated = documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                    .in(KbDocumentEntity::getStatus, List.of("queued", "parsing", "indexing"))
                    .apply("deleted_flag = FALSE")
                    .set(KbDocumentEntity::getStatus, "failed")
                    .set(KbDocumentEntity::getErrorMessage, "服务重启导致处理中断，请点击重试")
                    .set(KbDocumentEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
            if (updated > 0) {
                log.info("Recovered {} interrupted KB documents on startup", updated);
            }
        } catch (Exception ex) {
            log.warn("Skip interrupted KB document recovery: {}", ex.getMessage());
        }
    }

    /**
     * Phase 2 图谱模块可选注册的文档删除/变更联动钩子（清理 L2 节点并标 stale）
     */
    private final List<BiConsumer<Long, Long>> documentChangeListeners = new CopyOnWriteArrayList<>();

    public void registerDocumentChangeListener(BiConsumer<Long, Long> listener) {
        if (listener != null) {
            documentChangeListeners.add(listener);
        }
    }

    /**
     * 上传并处理文档（支持 SHA-256 防重与显式覆盖，Direct / QA 双模式，自动向量化或优雅降级）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> uploadAndProcessDocument(
            String organizationId,
            Long kbId,
            String fileName,
            byte[] contentBytes,
            String processModeParam,
            Integer chunkSizeParam,
            Integer chunkOverlapParam,
            String separatorParam,
            boolean overwrite,
            String actorId,
            String actorName) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        if (contentBytes == null || contentBytes.length == 0) {
            throw DenApiException.badRequest("empty_file", "上传文件不能为空");
        }
        if (contentBytes.length > MAX_FILE_BYTES) {
            throw DenApiException.badRequest("file_too_large", "单文件大小不能超过 20 MB");
        }
        String ext = documentParser.extractExtension(fileName);
        if (!KbDocumentParser.SUPPORTED_EXTS.contains(ext)) {
            throw DenApiException.badRequest("unsupported_file_type",
                    "仅支持 .md / .txt / .pdf / .docx / .xlsx / .csv / .pptx 格式");
        }

        String sha256 = sha256Hex(contentBytes);
        KbDocumentEntity existing = documentDao.selectOne(
                new LambdaQueryWrapper<KbDocumentEntity>()
                        .eq(KbDocumentEntity::getKbId, kbId)
                        .eq(KbDocumentEntity::getFileSha256, sha256)
                        .apply("deleted_flag = FALSE")
                        .last("LIMIT 1"));
        if (existing != null && !overwrite) {
            throw new DenApiException(409, "duplicate_document",
                    "知识库中已存在相同内容文档「" + existing.getFileName() + "」（" + existing.getDocNo() + "），如需替换请勾选覆盖上传");
        }

        String mode = "qa".equalsIgnoreCase(processModeParam) ? "qa" : "direct";
        int chunkSize = chunkSizeParam != null ? Math.max(100, Math.min(4000, chunkSizeParam)) : kb.getChunkSize();
        int chunkOverlap = chunkOverlapParam != null
                ? Math.max(0, Math.min(chunkSize - 1, chunkOverlapParam))
                : kb.getChunkOverlap();
        String separator = separatorParam != null ? separatorParam : kb.getChunkSeparator();

        String storageRelPath = saveFileSafely(organizationId, kbId, ext, contentBytes);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        KbDocumentEntity doc;
        if (existing != null) {
            // 覆盖更新：清理旧分块并复用文档记录
            chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, existing.getId()));
            doc = existing;
            doc.setFileName(fileName);
            doc.setFileExt(ext);
            doc.setFileSize((long) contentBytes.length);
            doc.setStoragePath(storageRelPath);
            doc.setProcessMode(mode);
            doc.setChunkSize(chunkSize);
            doc.setChunkOverlap(chunkOverlap);
            doc.setChunkSeparator(separator);
            doc.setStatus("parsing");
            doc.setErrorMessage(null);
            doc.setChunkCount(0);
            doc.setVectorCount(0);
            doc.setTotalChunks(0);
            doc.setProcessedChunks(0);
            doc.setUpdateUserId(actorId);
            doc.setUpdateUserName(actorName);
            doc.setUpdateTime(now);
            documentDao.updateById(doc);
        } else {
            doc = new KbDocumentEntity();
            doc.setDocNo(kbBaseService.nextBusinessNo(SerialNumberIdEnum.KB_DOC_NO, "DOC"));
            doc.setOrganizationId(organizationId);
            doc.setKbId(kbId);
            doc.setFileName(fileName);
            doc.setFileExt(ext);
            doc.setFileSize((long) contentBytes.length);
            doc.setFileSha256(sha256);
            doc.setStoragePath(storageRelPath);
            doc.setProcessMode(mode);
            doc.setChunkSize(chunkSize);
            doc.setChunkOverlap(chunkOverlap);
            doc.setChunkSeparator(separator);
            doc.setStatus("parsing");
            doc.setChunkCount(0);
            doc.setVectorCount(0);
            doc.setTotalChunks(0);
            doc.setProcessedChunks(0);
            doc.setCreateUserId(actorId);
            doc.setCreateUserName(actorName);
            doc.setCreateTime(now);
            doc.setUpdateUserId(actorId);
            doc.setUpdateUserName(actorName);
            doc.setUpdateTime(now);
            doc.setDeletedFlag(false);
            documentDao.insert(doc);
        }

        processDocumentContent(kb, doc, contentBytes, actorId);
        markGraphStale(kb, doc.getId());
        auditLogService.record(organizationId, actorId, "kb.doc.upload", "kb_document", String.valueOf(doc.getId()),
                Map.of("kbId", kbId, "docNo", doc.getDocNo(), "fileName", doc.getFileName(), "mode", mode));
        return toDocumentVo(doc);
    }

    /**
     * 异步提交文档入库：落盘并写入 queued 状态后立即返回，事务提交后交由专用线程池解析入库并推进进度。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitDocumentAsync(
            String organizationId,
            Long kbId,
            String fileName,
            byte[] contentBytes,
            String processModeParam,
            Integer chunkSizeParam,
            Integer chunkOverlapParam,
            String separatorParam,
            boolean overwrite,
            String actorId,
            String actorName) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        if (contentBytes == null || contentBytes.length == 0) {
            throw DenApiException.badRequest("empty_file", "上传文件不能为空");
        }
        if (contentBytes.length > MAX_FILE_BYTES) {
            throw DenApiException.badRequest("file_too_large", "单文件大小不能超过 20 MB");
        }
        String ext = documentParser.extractExtension(fileName);
        if (!KbDocumentParser.SUPPORTED_EXTS.contains(ext)) {
            throw DenApiException.badRequest("unsupported_file_type",
                    "仅支持 .md / .txt / .pdf / .docx / .xlsx / .csv / .pptx 格式");
        }

        String sha256 = sha256Hex(contentBytes);
        KbDocumentEntity existing = documentDao.selectOne(
                new LambdaQueryWrapper<KbDocumentEntity>()
                        .eq(KbDocumentEntity::getKbId, kbId)
                        .eq(KbDocumentEntity::getFileSha256, sha256)
                        .apply("deleted_flag = FALSE")
                        .last("LIMIT 1"));
        if (existing != null && !overwrite) {
            throw new DenApiException(409, "duplicate_document",
                    "知识库中已存在相同内容文档「" + existing.getFileName() + "」（" + existing.getDocNo() + "），如需替换请勾选覆盖上传");
        }

        String mode = "qa".equalsIgnoreCase(processModeParam) ? "qa" : "direct";
        int chunkSize = chunkSizeParam != null ? Math.max(100, Math.min(4000, chunkSizeParam)) : kb.getChunkSize();
        int chunkOverlap = chunkOverlapParam != null
                ? Math.max(0, Math.min(chunkSize - 1, chunkOverlapParam))
                : kb.getChunkOverlap();
        String separator = separatorParam != null ? separatorParam : kb.getChunkSeparator();

        String storageRelPath = saveFileSafely(organizationId, kbId, ext, contentBytes);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        KbDocumentEntity doc;
        if (existing != null) {
            chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, existing.getId()));
            doc = existing;
            doc.setFileName(fileName);
            doc.setFileExt(ext);
            doc.setFileSize((long) contentBytes.length);
            doc.setStoragePath(storageRelPath);
            doc.setProcessMode(mode);
            doc.setChunkSize(chunkSize);
            doc.setChunkOverlap(chunkOverlap);
            doc.setChunkSeparator(separator);
            doc.setStatus("queued");
            doc.setErrorMessage(null);
            doc.setChunkCount(0);
            doc.setVectorCount(0);
            doc.setTotalChunks(0);
            doc.setProcessedChunks(0);
            doc.setUpdateUserId(actorId);
            doc.setUpdateUserName(actorName);
            doc.setUpdateTime(now);
            documentDao.updateById(doc);
        } else {
            doc = new KbDocumentEntity();
            doc.setDocNo(kbBaseService.nextBusinessNo(SerialNumberIdEnum.KB_DOC_NO, "DOC"));
            doc.setOrganizationId(organizationId);
            doc.setKbId(kbId);
            doc.setFileName(fileName);
            doc.setFileExt(ext);
            doc.setFileSize((long) contentBytes.length);
            doc.setFileSha256(sha256);
            doc.setStoragePath(storageRelPath);
            doc.setProcessMode(mode);
            doc.setChunkSize(chunkSize);
            doc.setChunkOverlap(chunkOverlap);
            doc.setChunkSeparator(separator);
            doc.setStatus("queued");
            doc.setChunkCount(0);
            doc.setVectorCount(0);
            doc.setTotalChunks(0);
            doc.setProcessedChunks(0);
            doc.setCreateUserId(actorId);
            doc.setCreateUserName(actorName);
            doc.setCreateTime(now);
            doc.setUpdateUserId(actorId);
            doc.setUpdateUserName(actorName);
            doc.setUpdateTime(now);
            doc.setDeletedFlag(false);
            documentDao.insert(doc);
        }

        auditLogService.record(organizationId, actorId, "kb.doc.upload_async", "kb_document", String.valueOf(doc.getId()),
                Map.of("kbId", kbId, "docNo", doc.getDocNo(), "fileName", doc.getFileName(), "mode", mode));

        final Long targetDocId = doc.getId();
        Runnable task = () -> executeAsyncIngestion(organizationId, kbId, targetDocId, actorId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    kbIngestionExecutor.execute(task);
                }
            });
        } else {
            kbIngestionExecutor.execute(task);
        }
        return toDocumentVo(doc);
    }

    private void executeAsyncIngestion(String organizationId, Long kbId, Long docId, String actorId) {
        try {
            KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
            KbDocumentEntity doc = documentDao.selectById(docId);
            if (doc == null || Boolean.TRUE.equals(doc.getDeletedFlag())) {
                return;
            }
            doc.setStatus("parsing");
            doc.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
            documentDao.updateById(doc);

            byte[] bytes = readStoredFile(doc.getStoragePath());
            processDocumentContent(kb, doc, bytes, actorId);
            markGraphStale(kb, docId);
        } catch (Exception ex) {
            log.warn("Async KB ingestion failed for docId={}: {}", docId, ex.getMessage());
            documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                    .eq(KbDocumentEntity::getId, docId)
                    .set(KbDocumentEntity::getStatus, "failed")
                    .set(KbDocumentEntity::getErrorMessage,
                            ex.getMessage() != null && ex.getMessage().length() > 500
                                    ? ex.getMessage().substring(0, 500) : ex.getMessage())
                    .set(KbDocumentEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
        }
    }

    /**
     * 对异常或待处理文档一键重试解析与向量化。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> retryDocument(String organizationId, Long kbId, Long docId, String actorId, String actorName) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        KbDocumentEntity doc = requireDocInKb(organizationId, kbId, docId);
        byte[] bytes = readStoredFile(doc.getStoragePath());
        chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId));
        doc.setStatus("parsing");
        doc.setErrorMessage(null);
        doc.setUpdateUserId(actorId);
        doc.setUpdateUserName(actorName);
        doc.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        documentDao.updateById(doc);

        processDocumentContent(kb, doc, bytes, actorId);
        markGraphStale(kb, docId);
        return toDocumentVo(doc);
    }

    /**
     * 删除文档：逻辑删除文档、物理清理分块并联动将图谱标为 stale。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDocument(String organizationId, Long kbId, Long docId, String actorId, String actorName) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        KbDocumentEntity doc = requireDocInKb(organizationId, kbId, docId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getId, docId)
                .setSql("deleted_flag = TRUE")
                .set(KbDocumentEntity::getUpdateUserId, actorId)
                .set(KbDocumentEntity::getUpdateUserName, actorName)
                .set(KbDocumentEntity::getUpdateTime, now));
        chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId));
        markGraphStale(kb, docId);
        auditLogService.record(organizationId, actorId, "kb.doc.delete", "kb_document", String.valueOf(docId),
                Map.of("kbId", kbId, "docNo", doc.getDocNo(), "fileName", doc.getFileName()));
    }

    /**
     * 查询某知识库的文档列表。
     */
    public List<Map<String, Object>> listDocuments(String organizationId, Long kbId, String keyword, String status) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        LambdaQueryWrapper<KbDocumentEntity> wrapper = new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getOrganizationId, organizationId)
                .eq(KbDocumentEntity::getKbId, kbId)
                .apply("deleted_flag = FALSE")
                .orderByDesc(KbDocumentEntity::getCreateTime);
        if (StringUtils.hasText(status) && !"all".equalsIgnoreCase(status)) {
            wrapper.eq(KbDocumentEntity::getStatus, status.trim());
        }
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (KbDocumentEntity doc : documentDao.selectList(wrapper)) {
            if (kw != null && !doc.getFileName().toLowerCase().contains(kw) && !doc.getDocNo().toLowerCase().contains(kw)) {
                continue;
            }
            rows.add(toDocumentVo(doc));
        }
        return rows;
    }

    /**
     * 查看某文档下的全部分块列表。
     */
    public List<Map<String, Object>> listDocumentChunks(String organizationId, Long kbId, Long docId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        requireDocInKb(organizationId, kbId, docId);
        List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getOrganizationId, organizationId)
                .eq(KbChunkEntity::getKbId, kbId)
                .eq(KbChunkEntity::getDocumentId, docId)
                .orderByAsc(KbChunkEntity::getChunkIndex)
                .orderByAsc(KbChunkEntity::getId));
        return chunks.stream().map(this::toChunkVo).toList();
    }

    /**
     * 手工补录一条分块或 QA 问答对并自动重算向量。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> addManualChunk(
            String organizationId, Long kbId, Long docId, Map<String, Object> body, String actorId) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        KbDocumentEntity doc = requireDocInKb(organizationId, kbId, docId);

        String chunkType = "qa".equalsIgnoreCase(asString(body.get("chunkType"))) ? "qa" : "text";
        String question = trimToNull(asString(body.get("question")));
        String content = trimToNull(asString(body.get("content")));
        if (content == null) {
            throw DenApiException.badRequest("empty_chunk_content", "分块正文/答案不能为空");
        }
        if ("qa".equals(chunkType) && question == null) {
            throw DenApiException.badRequest("empty_qa_question", "QA 模式必须填写标准问题");
        }

        Long existingCount = chunkDao.selectCount(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        KbChunkEntity chunk = new KbChunkEntity();
        chunk.setOrganizationId(organizationId);
        chunk.setKbId(kbId);
        chunk.setDocumentId(docId);
        chunk.setChunkIndex(existingCount.intValue());
        chunk.setChunkType(chunkType);
        chunk.setSectionTitle(trimToNull(asString(body.get("sectionTitle"))));
        chunk.setPageNumber(body.get("pageNumber") instanceof Number n ? n.intValue() : null);
        chunk.setQuestion(question);
        chunk.setContent(content);
        chunk.setSearchText(buildSearchText(chunkType, chunk.getSectionTitle(), question, content));
        chunk.setCharCount(content.length());
        chunk.setEnabled(true);
        chunk.setCreateUserId(actorId);
        chunk.setCreateTime(now);
        chunk.setUpdateUserId(actorId);
        chunk.setUpdateTime(now);
        chunkDao.insert(chunk);

        boolean vectorized = tryVectorizeChunk(kb, chunk);
        refreshDocumentStats(doc);
        if (vectorized) {
            chunk = chunkDao.selectById(chunk.getId());
        }
        return toChunkVo(chunk);
    }

    /**
     * 在线编辑单条分块内容、QA 或启停状态，保存后自动重算该条向量。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateChunk(
            String organizationId, Long kbId, Long chunkId, Map<String, Object> body, String actorId) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        KbChunkEntity chunk = chunkDao.selectById(chunkId);
        if (chunk == null || !kbId.equals(chunk.getKbId()) || !organizationId.equals(chunk.getOrganizationId())) {
            throw DenApiException.notFound("分块不存在");
        }
        boolean textChanged = false;
        if (body.containsKey("question")) {
            chunk.setQuestion(trimToNull(asString(body.get("question"))));
            textChanged = true;
        }
        if (body.containsKey("content")) {
            String content = trimToNull(asString(body.get("content")));
            if (content == null) {
                throw DenApiException.badRequest("empty_chunk_content", "分块正文不能为空");
            }
            chunk.setContent(content);
            chunk.setCharCount(content.length());
            textChanged = true;
        }
        if (body.containsKey("sectionTitle")) {
            chunk.setSectionTitle(trimToNull(asString(body.get("sectionTitle"))));
            textChanged = true;
        }
        if (body.containsKey("enabled") && body.get("enabled") instanceof Boolean b) {
            chunk.setEnabled(b);
        }
        if (textChanged) {
            chunk.setSearchText(buildSearchText(chunk.getChunkType(), chunk.getSectionTitle(), chunk.getQuestion(), chunk.getContent()));
        }
        chunk.setUpdateUserId(actorId);
        chunk.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        chunkDao.updateById(chunk);

        if (textChanged) {
            tryVectorizeChunk(kb, chunk);
            chunk = chunkDao.selectById(chunkId);
        }
        return toChunkVo(chunk);
    }

    /**
     * 删除单条分块并刷新文档统计。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteChunk(String organizationId, Long kbId, Long chunkId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        KbChunkEntity chunk = chunkDao.selectById(chunkId);
        if (chunk == null || !kbId.equals(chunk.getKbId()) || !organizationId.equals(chunk.getOrganizationId())) {
            return;
        }
        Long docId = chunk.getDocumentId();
        chunkDao.deleteById(chunkId);
        KbDocumentEntity doc = documentDao.selectById(docId);
        if (doc != null) {
            refreshDocumentStats(doc);
        }
    }

    /**
     * 更换 Embedding 模型后一键重建指定知识库全部活跃分块的向量。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reindexKb(String organizationId, Long kbId, String actorId) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        vectorStore.clearKbEmbeddings(kbId);
        kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getId, kbId)
                .set(KbBaseEntity::getEmbeddingDim, null)
                .set(KbBaseEntity::getUpdateUserId, actorId)
                .set(KbBaseEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
        kb.setEmbeddingDim(null);

        List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getKbId, kbId)
                .apply("enabled = TRUE"));
        int vectorized = 0;
        for (KbChunkEntity chunk : chunks) {
            if (tryVectorizeChunk(kb, chunk)) {
                vectorized++;
            }
        }
        for (KbDocumentEntity doc : documentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getKbId, kbId)
                .apply("deleted_flag = FALSE"))) {
            refreshDocumentStats(doc);
        }
        return Map.of("kbId", String.valueOf(kbId), "totalChunks", chunks.size(), "vectorizedChunks", vectorized);
    }

    private void processDocumentContent(KbBaseEntity kb, KbDocumentEntity doc, byte[] bytes, String actorId) {
        try {
            List<KbParsedChunk> parsed = documentParser.parseAndChunk(
                    doc.getFileName(), bytes, doc.getChunkSize(), doc.getChunkOverlap(), doc.getChunkSeparator());
            doc.setStatus("indexing");
            doc.setTotalChunks(parsed.size());
            doc.setProcessedChunks(0);
            documentDao.updateById(doc);

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            int totalInserted = 0;
            int totalVectorized = 0;
            int seq = 0;
            int processedUnits = 0;

            for (KbParsedChunk item : parsed) {
                if ("qa".equals(doc.getProcessMode())) {
                    List<QaPair> pairs = extractQaPairs(kb, item);
                    for (QaPair pair : pairs) {
                        KbChunkEntity chunk = new KbChunkEntity();
                        chunk.setOrganizationId(kb.getOrganizationId());
                        chunk.setKbId(kb.getId());
                        chunk.setDocumentId(doc.getId());
                        chunk.setChunkIndex(seq++);
                        chunk.setChunkType("qa");
                        chunk.setSectionTitle(item.getSectionTitle());
                        chunk.setPageNumber(item.getPageNumber());
                        chunk.setQuestion(pair.question());
                        chunk.setContent(pair.answer());
                        chunk.setSearchText(pair.question());
                        chunk.setCharCount(pair.answer().length());
                        chunk.setEnabled(true);
                        chunk.setCreateUserId(actorId);
                        chunk.setCreateTime(now);
                        chunk.setUpdateUserId(actorId);
                        chunk.setUpdateTime(now);
                        chunkDao.insert(chunk);
                        totalInserted++;
                        if (tryVectorizeChunk(kb, chunk)) {
                            totalVectorized++;
                        }
                    }
                } else {
                    KbChunkEntity chunk = new KbChunkEntity();
                    chunk.setOrganizationId(kb.getOrganizationId());
                    chunk.setKbId(kb.getId());
                    chunk.setDocumentId(doc.getId());
                    chunk.setChunkIndex(seq++);
                    chunk.setChunkType("text");
                    chunk.setSectionTitle(item.getSectionTitle());
                    chunk.setPageNumber(item.getPageNumber());
                    chunk.setContent(item.getContent());
                    chunk.setSearchText(buildSearchText("text", item.getSectionTitle(), null, item.getContent()));
                    chunk.setCharCount(item.getCharCount());
                    chunk.setEnabled(true);
                    chunk.setCreateUserId(actorId);
                    chunk.setCreateTime(now);
                    chunk.setUpdateUserId(actorId);
                    chunk.setUpdateTime(now);
                    chunkDao.insert(chunk);
                    totalInserted++;
                    if (tryVectorizeChunk(kb, chunk)) {
                        totalVectorized++;
                    }
                }
                processedUnits++;
                if (processedUnits % 5 == 0 || processedUnits == parsed.size()) {
                    documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                            .eq(KbDocumentEntity::getId, doc.getId())
                            .set(KbDocumentEntity::getProcessedChunks, processedUnits)
                            .set(KbDocumentEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
                }
            }

            doc.setStatus("ready");
            doc.setChunkCount(totalInserted);
            doc.setVectorCount(totalVectorized);
            doc.setTotalChunks(parsed.size());
            doc.setProcessedChunks(parsed.size());
            doc.setErrorMessage(null);
            doc.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
            documentDao.updateById(doc);
        } catch (Exception ex) {
            log.warn("Document processing failed for docId={}: {}", doc.getId(), ex.getMessage());
            doc.setStatus("failed");
            String msg = ex.getMessage() != null ? ex.getMessage() : "文档解析异常";
            doc.setErrorMessage(msg.length() > 500 ? msg.substring(0, 500) : msg);
            doc.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
            documentDao.updateById(doc);
        }
    }

    /**
     * QA 模式提取：优先调用组织对话模型提炼 Q&A JSON 数组，未配模型或解析失败时自动规则兜底生成 1 条 QA。
     */
    private List<QaPair> extractQaPairs(KbBaseEntity kb, KbParsedChunk chunk) {
        String systemPrompt = "你是企业知识库整理助手。请根据给定的原文片段，提炼 1~3 组忠实于原文的问答对，只输出 JSON 数组：[{\"q\":\"问题\",\"a\":\"答案\"}]，不要输出其他任何文字。";
        Optional<String> rawOpt = embeddingClient.extract(kb.getOrganizationId(), kb.getId(),
                com.haoz.openwork.gateway.api.GatewayInferenceFacade.Purpose.INGEST_QA,
                kb.getQaModelAlias(), systemPrompt, chunk.getContent());
        if (rawOpt.isPresent()) {
            try {
                String jsonText = extractJsonArray(rawOpt.get());
                JsonNode arr = objectMapper.readTree(jsonText);
                if (arr.isArray() && !arr.isEmpty()) {
                    List<QaPair> result = new ArrayList<>();
                    for (JsonNode n : arr) {
                        String q = trimToNull(n.path("q").asText(null));
                        String a = trimToNull(n.path("a").asText(null));
                        if (q != null && a != null) {
                            result.add(new QaPair(q, a));
                        }
                    }
                    if (!result.isEmpty()) {
                        return result;
                    }
                }
            } catch (Exception ex) {
                log.debug("问答提取结果不可用，回退本地规则");
            }
        }
        // 规则兜底：按章节标题或首句生成问题
        String fallbackQ = StringUtils.hasText(chunk.getSectionTitle())
                ? "关于「" + chunk.getSectionTitle() + "」的具体规定是什么？"
                : firstSentenceQuestion(chunk.getContent());
        return List.of(new QaPair(fallbackQ, chunk.getContent()));
    }

    private boolean tryVectorizeChunk(KbBaseEntity kb, KbChunkEntity chunk) {
        if (!StringUtils.hasText(kb.getEmbeddingProviderId()) || !StringUtils.hasText(kb.getEmbeddingModel())) {
            return false;
        }
        Optional<float[]> vecOpt = embeddingClient.embed(
                KbEmbeddingClient.Context.ingest(kb.getOrganizationId(), kb.getId()),
                kb.getEmbeddingProviderId(), kb.getEmbeddingModel(), chunk.getSearchText());
        if (vecOpt.isEmpty()) {
            return false;
        }
        float[] vec = vecOpt.get();
        if (kb.getEmbeddingDim() == null) {
            kb.setEmbeddingDim(vec.length);
            kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                    .eq(KbBaseEntity::getId, kb.getId())
                    .set(KbBaseEntity::getEmbeddingDim, vec.length));
        }
        vectorStore.upsertEmbedding(chunk.getId(), vec);
        return true;
    }

    private void refreshDocumentStats(KbDocumentEntity doc) {
        Long total = chunkDao.selectCount(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getDocumentId, doc.getId()));
        Long vectorized = chunkDao.selectCount(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getDocumentId, doc.getId())
                .isNotNull(KbChunkEntity::getEmbeddingDim));
        doc.setChunkCount(total.intValue());
        doc.setVectorCount(vectorized.intValue());
        doc.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        documentDao.updateById(doc);
    }

    private void markGraphStale(KbBaseEntity kb, Long docId) {
        if ("ready".equals(kb.getGraphStatus())) {
            kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                    .eq(KbBaseEntity::getId, kb.getId())
                    .set(KbBaseEntity::getGraphStatus, "stale")
                    .set(KbBaseEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
        }
        for (BiConsumer<Long, Long> listener : documentChangeListeners) {
            try {
                listener.accept(kb.getId(), docId);
            } catch (Exception ignored) {
                // 不阻塞文档主流程
            }
        }
    }

    private String saveFileSafely(String organizationId, Long kbId, String ext, byte[] bytes) {
        String safeFile = UlidGenerator.nextId("kbf_") + "." + ext;
        Path dir = Paths.get(storageDir, organizationId, String.valueOf(kbId)).normalize();
        Path target = dir.resolve(safeFile).normalize();
        if (!target.startsWith(dir)) {
            throw DenApiException.badRequest("invalid_storage_path", "非法存储路径");
        }
        try {
            Files.createDirectories(dir);
            Files.write(target, bytes);
        } catch (IOException ex) {
            throw DenApiException.badRequest("file_save_failed", "保存文件失败：" + ex.getMessage());
        }
        return organizationId + "/" + kbId + "/" + safeFile;
    }

    private byte[] readStoredFile(String relPath) {
        Path base = Paths.get(storageDir).normalize();
        Path target = base.resolve(relPath).normalize();
        if (!target.startsWith(base) || !Files.exists(target)) {
            throw DenApiException.notFound("原始文档文件不存在，请重新上传");
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException ex) {
            throw DenApiException.badRequest("file_read_failed", "读取原始文件失败");
        }
    }

    /** 核验文档和库的双重归属，拒绝历史脏数据。 */
    private KbDocumentEntity requireDocInKb(String organizationId, Long kbId, Long docId) {
        KbDocumentEntity doc = documentDao.selectById(docId);
        if (doc == null || Boolean.TRUE.equals(doc.getDeletedFlag()) || !kbId.equals(doc.getKbId())
                || !organizationId.equals(doc.getOrganizationId())) {
            throw DenApiException.notFound("文档不存在");
        }
        return doc;
    }

    private String buildSearchText(String chunkType, String sectionTitle, String question, String content) {
        if ("qa".equals(chunkType) && StringUtils.hasText(question)) {
            return question.trim();
        }
        if (StringUtils.hasText(sectionTitle)) {
            return sectionTitle.trim() + "\n" + content.trim();
        }
        return content.trim();
    }

    private String extractJsonArray(String text) {
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        return (start >= 0 && end > start) ? text.substring(start, end + 1) : text;
    }

    private String firstSentenceQuestion(String content) {
        String clean = content.replaceAll("\\s+", " ").trim();
        String head = clean.length() > 40 ? clean.substring(0, 40) : clean;
        return head + " 的相关说明是什么？";
    }

    private String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private Map<String, Object> toDocumentVo(KbDocumentEntity doc) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", String.valueOf(doc.getId()));
        vo.put("docNo", doc.getDocNo());
        vo.put("kbId", String.valueOf(doc.getKbId()));
        vo.put("fileName", doc.getFileName());
        vo.put("fileExt", doc.getFileExt());
        vo.put("fileSize", doc.getFileSize());
        vo.put("processMode", doc.getProcessMode());
        vo.put("chunkSize", doc.getChunkSize());
        vo.put("chunkOverlap", doc.getChunkOverlap());
        vo.put("status", doc.getStatus());
        vo.put("errorMessage", doc.getErrorMessage());
        vo.put("chunkCount", doc.getChunkCount());
        vo.put("vectorCount", doc.getVectorCount());
        vo.put("totalChunks", doc.getTotalChunks() != null ? doc.getTotalChunks() : 0);
        vo.put("processedChunks", doc.getProcessedChunks() != null ? doc.getProcessedChunks() : 0);
        vo.put("createUserName", doc.getCreateUserName());
        vo.put("createTime", doc.getCreateTime() != null ? doc.getCreateTime().toInstant().toString() : null);
        return vo;
    }

    private Map<String, Object> toChunkVo(KbChunkEntity c) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", String.valueOf(c.getId()));
        vo.put("kbId", String.valueOf(c.getKbId()));
        vo.put("documentId", String.valueOf(c.getDocumentId()));
        vo.put("chunkIndex", c.getChunkIndex());
        vo.put("chunkType", c.getChunkType());
        vo.put("sectionTitle", c.getSectionTitle());
        vo.put("pageNumber", c.getPageNumber());
        vo.put("question", c.getQuestion());
        vo.put("content", c.getContent());
        vo.put("charCount", c.getCharCount());
        vo.put("vectorized", c.getEmbeddingDim() != null);
        vo.put("embeddingDim", c.getEmbeddingDim());
        vo.put("enabled", Boolean.TRUE.equals(c.getEnabled()));
        return vo;
    }

    private String asString(Object val) {
        return val == null ? null : String.valueOf(val);
    }

    private String trimToNull(String val) {
        if (val == null) {
            return null;
        }
        String t = val.trim();
        return t.isEmpty() ? null : t;
    }

    private record QaPair(String question, String answer) {}
}
