package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.config.KbAsyncConfig;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.parser.KbFilePolicy;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
import com.haoz.openwork.den.module.kb.store.KbDocumentStorage;
import com.haoz.openwork.den.module.kb.store.KbVectorStore;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.lab1024.sa.base.module.support.serialnumber.constant.SerialNumberIdEnum;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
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

    public static final long MAX_FILE_BYTES = KbFilePolicy.MAX_BYTES;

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

    private final KbDocumentStorage storage;
    private final TransactionTemplate transactions;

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
            log.warn("知识库中断任务恢复失败，请检查数据库");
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
     * 旧版同步入口保留入参，但不再允许覆盖同指纹的有效件。
     */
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
        var doc = transactions.execute(status -> prepare(kb, fileName, contentBytes, processModeParam, chunkSizeParam,
                chunkOverlapParam, separatorParam, actorId, actorName, null));
        executeAsyncIngestion(organizationId, kbId, doc.getId(), actorId, null);
        return toDocumentVo(requireDocInKb(organizationId, kbId, doc.getId()));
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
        return submitDocumentAsync(organizationId, kbId, fileName, contentBytes, processModeParam, chunkSizeParam,
                chunkOverlapParam, separatorParam, overwrite, actorId, actorName, null, null);
    }

    /** 替换必须显式指定同库有效件及管理员确认时的修订，后台发布时再次核实。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitDocumentAsync(String organizationId, Long kbId, String fileName,
            byte[] contentBytes, String processModeParam, Integer chunkSizeParam, Integer chunkOverlapParam,
            String separatorParam, boolean overwrite, String actorId, String actorName,
            Long replacesDocumentId, Long expectedRevision) {
        var kb = replacesDocumentId == null ? kbBaseService.requireKbInOrg(organizationId, kbId)
                : kbBaseService.lockKb(organizationId, kbId, expectedRevision);
        if (replacesDocumentId != null) requirePublished(kb, replacesDocumentId);
        var doc = prepare(kb, fileName, contentBytes, processModeParam, chunkSizeParam, chunkOverlapParam,
                separatorParam, actorId, actorName, replacesDocumentId);
        auditLogService.record(organizationId, actorId, "kb.doc.upload_async", "kb_document", String.valueOf(doc.getId()),
                Map.of("kbId", kbId, "docNo", doc.getDocNo(), "mode", doc.getProcessMode()));
        schedule(organizationId, kbId, doc.getId(), actorId, expectedRevision);
        return toDocumentVo(doc);
    }

    /** 同步和异步共用既有去重约束，永不在重复提交时删除原分块。 */
    private KbDocumentEntity prepare(KbBaseEntity kb, String fileName, byte[] contentBytes, String processModeParam,
            Integer chunkSizeParam, Integer chunkOverlapParam, String separatorParam, String actorId, String actorName,
            Long replacesDocumentId) {
        Long kbId = kb.getId();
        if (!"active".equals(kb.getStatus())) throw DenApiException.conflict("kb_archived", "归档库不可上传");
        String ext = documentParser.extractExtension(fileName);
        KbFilePolicy.validate(fileName, ext, contentBytes);
        String sha256 = KbDocumentStorage.sha256(contentBytes);
        KbDocumentEntity existing = documentDao.selectOne(
                new LambdaQueryWrapper<KbDocumentEntity>()
                        .eq(KbDocumentEntity::getKbId, kbId)
                        .eq(KbDocumentEntity::getFileSha256, sha256)
                        .apply("deleted_flag = FALSE")
                        .last("LIMIT 1"));
        if (existing != null) throw DenApiException.conflict("duplicate_document", "库内已有相同文件，请检查已有文档或重试失败项");

        String mode = "qa".equalsIgnoreCase(processModeParam) ? "qa" : "direct";
        int chunkSize = chunkSizeParam != null ? Math.max(100, Math.min(4000, chunkSizeParam)) : kb.getChunkSize();
        int chunkOverlap = Math.max(0, Math.min(Math.min(500, chunkSize - 1),
                chunkOverlapParam == null ? kb.getChunkOverlap() : chunkOverlapParam));
        String separator = separatorParam != null ? separatorParam : kb.getChunkSeparator();
        if (separator != null && separator.length() > 64) throw DenApiException.badRequest("separator_too_long", "分隔符过长");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        var doc = new KbDocumentEntity();
        doc.setOrganizationId(kb.getOrganizationId());
        doc.setKbId(kbId);
        doc.setFileName(fileName);
        doc.setFileExt(ext);
        doc.setFileSize((long) contentBytes.length);
        doc.setFileSha256(sha256);
        doc.setReplacesDocumentId(replacesDocumentId);
        storage.save(doc, contentBytes);
        doc.setDocNo(kbBaseService.nextBusinessNo(SerialNumberIdEnum.KB_DOC_NO, "DOC"));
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
        try {
            documentDao.insert(doc);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw DenApiException.conflict("duplicate_document", "文件已提交，请刷新文档列表");
        }
        return doc;
    }

    /** 提交成功后才允许工作线程读取新记录。 */
    private void schedule(String organizationId, Long kbId, Long targetDocId, String actorId, Long expectedRevision) {
        Runnable task = () -> executeAsyncIngestion(organizationId, kbId, targetDocId, actorId, expectedRevision);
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
    }

    /** CAS 领取任务，失败只标记未生效的新件，不对旧件做补偿性回写。 */
    private void executeAsyncIngestion(String organizationId, Long kbId, Long docId, String actorId, Long expectedRevision) {
        if (documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getOrganizationId, organizationId).eq(KbDocumentEntity::getKbId, kbId)
                .eq(KbDocumentEntity::getId, docId).apply("deleted_flag = FALSE").eq(KbDocumentEntity::getStatus, "queued")
                .set(KbDocumentEntity::getStatus, "parsing").set(KbDocumentEntity::getUpdateTime, OffsetDateTime.now())) != 1) return;
        try {
            KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
            var doc = requireDocInKb(organizationId, kbId, docId);
            if (!"active".equals(kb.getStatus())) throw DenApiException.conflict("kb_archived", "知识库已归档");
            processDocumentContent(kb, doc, actorId);
            transactions.executeWithoutResult(status -> publish(kb, doc, expectedRevision, actorId));
        } catch (Exception ex) {
            log.warn("异步入库失败 docId={}", docId);
            transactions.executeWithoutResult(status -> {
                int changed = documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                        .eq(KbDocumentEntity::getId, docId).apply("deleted_flag = FALSE")
                        .in(KbDocumentEntity::getStatus, List.of("parsing", "indexing"))
                        .set(KbDocumentEntity::getStatus, "failed")
                        .set(KbDocumentEntity::getErrorMessage, ex instanceof DenApiException
                                ? ex.getMessage() : "文档入库失败，请检查原件并重试")
                        .set(KbDocumentEntity::getUpdateTime, OffsetDateTime.now()));
                if (changed == 1) {
                    chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId));
                    auditLogService.record(organizationId, actorId, "kb.doc.failed", "kb_document", docId.toString(),
                            Map.of("kbId", kbId, "result", "failed", "reasonCode",
                                    ex instanceof DenApiException api ? api.getCode() : "ingestion_failed"));
                }
            });
        }
    }

    /** 发布临界区不调用模型，旧件、新件、修订和审计由同一事务切换。 */
    private void publish(KbBaseEntity prepared, KbDocumentEntity doc, Long expectedRevision, String actor) {
        Long previous = doc.getReplacesDocumentId();
        var kb = previous == null ? kbBaseService.lockCurrent(doc.getOrganizationId(), doc.getKbId())
                : kbBaseService.lockKb(doc.getOrganizationId(), doc.getKbId(), expectedRevision);
        if (!"active".equals(kb.getStatus())) throw DenApiException.conflict("kb_archived", "知识库已归档");
        if (!java.util.Objects.equals(kb.getEmbeddingProviderId(), prepared.getEmbeddingProviderId())
                || !java.util.Objects.equals(kb.getEmbeddingModel(), prepared.getEmbeddingModel())) {
            throw DenApiException.conflict("model_changed", "向量模型已变更，请重新入库");
        }
        if (doc.getVectorCount() > 0) confirmDimension(kb, prepared.getEmbeddingDim());
        if (previous != null) {
            requirePublished(kb, previous);
            retire(previous, actor, doc.getUpdateUserName());
        }
        var written = chunkDao.selectCount(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getDocumentId, doc.getId()).eq(KbChunkEntity::getKbId, kb.getId())
                .eq(KbChunkEntity::getOrganizationId, kb.getOrganizationId()).apply("enabled = TRUE"));
        if (written == 0 || written.intValue() != doc.getChunkCount() || !storage.available(doc)
                || documentDao.update(doc, new LambdaUpdateWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getId, doc.getId()).eq(KbDocumentEntity::getStatus, "indexing")
                .apply("deleted_flag = FALSE").set(KbDocumentEntity::getErrorMessage, null)) != 1) {
            throw DenApiException.conflict("incomplete_document", "文档校验未通过，请检查后重试");
        }
        changed(kb, previous == null ? doc.getId() : previous, actor);
        auditLogService.record(kb.getOrganizationId(), actor, previous == null ? "kb.doc.upload" : "kb.doc.replace",
                "kb_document", doc.getId().toString(), Map.of("kbId", kb.getId(), "docNo", doc.getDocNo(),
                        "previousId", previous == null ? "" : previous.toString(), "revision", kb.getRevision() + 1));
    }

    /** 文档生效或内容修改只推进一次库修订，处理进度不触发同步。 */
    private void changed(KbBaseEntity kb, Long documentId, String actor) {
        int count = kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getId, kb.getId()).eq(KbBaseEntity::getRevision, kb.getRevision())
                .eq(KbBaseEntity::getOrganizationId, kb.getOrganizationId()).apply("deleted_flag = FALSE")
                .eq(KbBaseEntity::getStatus, "active").setSql("revision = revision + 1")
                .set(KbBaseEntity::getUpdateTime, OffsetDateTime.now()).set(KbBaseEntity::getUpdateUserId, actor));
        if (count != 1) throw DenApiException.conflict("revision_conflict", "知识库已更新，请刷新后重新确认");
        if (documentId != null) markGraphStale(kb, documentId);
    }

    /** 替换和手动分块只允许当前有效原件。 */
    private KbDocumentEntity requirePublished(KbBaseEntity kb, Long id) {
        var doc = requireDocInKb(kb.getOrganizationId(), kb.getId(), id);
        if (!"active".equals(kb.getStatus()) || !storage.available(doc)) {
            throw DenApiException.conflict("invalid_source", "原版本不可用，请刷新后重新确认");
        }
        return doc;
    }

    /**
     * 对异常或待处理文档一键重试解析与向量化。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> retryDocument(String organizationId, Long kbId, Long docId, String actorId, String actorName,
                                             Long expectedRevision) {
        var kb = kbBaseService.lockCurrent(organizationId, kbId);
        KbDocumentEntity doc = requireDocInKb(organizationId, kbId, docId);
        if (doc.getReplacesDocumentId() != null) {
            kbBaseService.lockKb(organizationId, kbId, expectedRevision);
            requirePublished(kb, doc.getReplacesDocumentId());
        }
        if (!"failed".equals(doc.getStatus())) throw DenApiException.conflict("not_failed", "仅失败文档可重试");
        chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId));
        doc.setStatus("queued");
        doc.setProcessedChunks(0);
        doc.setTotalChunks(0);
        doc.setErrorMessage(null);
        doc.setUpdateUserId(actorId);
        doc.setUpdateUserName(actorName);
        doc.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        documentDao.update(doc, new LambdaUpdateWrapper<KbDocumentEntity>().eq(KbDocumentEntity::getId, docId)
                .set(KbDocumentEntity::getErrorMessage, null));
        schedule(organizationId, kbId, docId, actorId, expectedRevision);
        return toDocumentVo(doc);
    }

    /**
     * 删除文档：逻辑删除文档、物理清理分块并联动将图谱标为 stale。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDocument(String organizationId, Long kbId, Long docId, String actorId, String actorName) {
        KbBaseEntity kb = kbBaseService.lockCurrent(organizationId, kbId);
        KbDocumentEntity doc = requireDocInKb(organizationId, kbId, docId);
        if (!List.of("ready", "failed").contains(doc.getStatus())) throw DenApiException.conflict("processing", "请等待处理完成");
        retire(docId, actorId, actorName);
        if ("ready".equals(doc.getStatus())) changed(kb, docId, actorId);
        auditLogService.record(organizationId, actorId, "kb.doc.delete", "kb_document", String.valueOf(docId),
                Map.of("kbId", kbId, "docNo", doc.getDocNo()));
    }

    /** 旧件只软删元数据，已撤回分块不得继续被命中。 */
    private void retire(Long docId, String actorId, String actorName) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getId, docId)
                .setSql("deleted_flag = TRUE")
                .set(KbDocumentEntity::getUpdateUserId, actorId)
                .set(KbDocumentEntity::getUpdateUserName, actorName)
                .set(KbDocumentEntity::getUpdateTime, now));
        chunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId));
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
            boolean unavailable = "ready".equals(doc.getStatus()) && !storage.available(doc);
            if ("ready".equals(status) && unavailable) continue;
            if (kw != null && !doc.getFileName().toLowerCase().contains(kw) && !doc.getDocNo().toLowerCase().contains(kw)) {
                continue;
            }
            var row = toDocumentVo(doc);
            if (unavailable) {
                row.put("status", "unavailable");
                row.put("errorMessage", "原件或定位信息不可用，请核对存储和版本");
            }
            rows.add(row);
        }
        return rows;
    }

    /**
     * 查看某文档下的全部分块列表。
     */
    public List<Map<String, Object>> listDocumentChunks(String organizationId, Long kbId, Long docId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        var doc = requireDocInKb(organizationId, kbId, docId);
        var parsed = storage.source(doc);
        List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getOrganizationId, organizationId)
                .eq(KbChunkEntity::getKbId, kbId)
                .eq(KbChunkEntity::getDocumentId, docId)
                .orderByAsc(KbChunkEntity::getChunkIndex)
                .orderByAsc(KbChunkEntity::getId));
        return chunks.stream().map(chunk -> {
            var row = toChunkVo(chunk);
            var block = matchingBlock(parsed, chunk);
            if (block != null) row.put("locator", block.getLocator());
            return row;
        }).toList();
    }

    /** 按原位置、页码和正文比对；手工补录或仅语义相似不能充当原文。 */
    private KbParsedChunk matchingBlock(List<KbParsedChunk> parsed, KbChunkEntity chunk) {
        if (!Boolean.TRUE.equals(chunk.getEnabled())) return null;
        return KbParsedChunk.match(parsed, chunk.getChunkIndex(), chunk.getContent(), chunk.getPageNumber());
    }

    /** 按同版原件和启用分块求交。只在首屏按原文定位，后续游标为下一块在原件中的序号。 */
    public Map<String, Object> preview(String org, long kb, long docId, String version, String locator, String cursor) {
        if (cursor != null && (locator != null || !cursor.matches("0|[1-9][0-9]{0,8}"))) {
            throw DenApiException.badRequest("invalid_cursor", "分页参数无效");
        }
        var doc = requireDocInKb(org, kb, docId);
        if (!doc.getDocNo().equals(version) || !"ready".equals(doc.getStatus())) {
            throw DenApiException.conflict("source_changed", "资料已变更，请重新选择");
        }
        var blocks = storage.source(doc);
        int start = cursor == null ? 0 : Integer.parseInt(cursor);
        if (locator != null) {
            while (start < blocks.size() && !locator.equals(blocks.get(start).getLocator())) start++;
        }
        var rows = new ArrayList<Map<String, String>>();
        var result = new LinkedHashMap<String, Object>();
        int offset = start;
        while (offset < blocks.size() && rows.size() <= 3) {
            var chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                    .eq(KbChunkEntity::getOrganizationId, org).eq(KbChunkEntity::getKbId, kb)
                    .eq(KbChunkEntity::getDocumentId, docId).apply("enabled = TRUE")
                    .ge(KbChunkEntity::getChunkIndex, offset).lt(KbChunkEntity::getChunkIndex, blocks.size())
                    .orderByAsc(KbChunkEntity::getChunkIndex).last("LIMIT 16"));
            if (chunks.isEmpty()) break;
            for (var chunk : chunks) {
                offset = chunk.getChunkIndex() + 1;
                var block = matchingBlock(blocks, chunk);
                if (block == null) continue;
                if (rows.isEmpty() && (locator != null || cursor != null) && chunk.getChunkIndex() != start) {
                    throw DenApiException.conflict("source_changed", "原文已变更");
                }
                if (rows.size() == 3) {
                    result.put("nextCursor", chunk.getChunkIndex().toString());
                    break;
                }
                rows.add(Map.of("chunkId", chunk.getId().toString(), "locator", block.getLocator(), "text", block.getContent()));
            }
            if (result.containsKey("nextCursor") || chunks.size() < 16) break;
        }
        if (rows.isEmpty()) throw DenApiException.conflict("source_changed", "原文已变更");
        result.put("documentId", doc.getId().toString());
        result.put("sourceVersion", doc.getDocNo());
        result.put("fileName", doc.getFileName());
        result.put("paragraphs", rows);
        return result;
    }

    /** 入口先校验内容资格；这里按组织、库、不可变文档号和分块重新加载原件。 */
    public Map<String, Object> verifiedSource(String org, long kb, long docId, long chunkId, String version) {
        kbBaseService.requireKbInOrg(org, kb);
        var doc = requireDocInKb(org, kb, docId);
        var chunk = chunkDao.selectById(chunkId);
        if (!doc.getDocNo().equals(version) || chunk == null || !doc.getId().equals(chunk.getDocumentId())
                || !org.equals(chunk.getOrganizationId()) || !doc.getKbId().equals(chunk.getKbId())) {
            throw DenApiException.notFound("原文不存在或已变更");
        }
        var block = matchingBlock(storage.source(doc), chunk);
        if (block == null) throw DenApiException.conflict("source_changed", "分块无法与原件核对，请重新选择");
        return Map.of("documentId", doc.getId().toString(), "chunkId", chunk.getId().toString(),
                "fileName", doc.getFileName(), "sourceVersion", doc.getDocNo(), "locator", block.getLocator(),
                "content", block.getContent(), "sectionTitle", block.getSectionTitle() == null ? "" : block.getSectionTitle());
    }

    /**
     * 手工补录一条分块或 QA 问答对并自动重算向量。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> addManualChunk(
            String organizationId, Long kbId, Long docId, Map<String, Object> body, String actorId) {
        KbBaseEntity kb = kbBaseService.lockCurrent(organizationId, kbId);
        KbDocumentEntity doc = requirePublished(kb, docId);

        String chunkType = "qa".equalsIgnoreCase(asString(body.get("chunkType"))) ? "qa" : "text";
        String question = trimToNull(asString(body.get("question")));
        String content = trimToNull(asString(body.get("content")));
        if (content == null) {
            throw DenApiException.badRequest("empty_chunk_content", "分块正文/答案不能为空");
        }
        if ("qa".equals(chunkType) && question == null) {
            throw DenApiException.badRequest("empty_qa_question", "QA 模式必须填写标准问题");
        }

        var last = chunkDao.selectOne(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getDocumentId, docId)
                .orderByDesc(KbChunkEntity::getChunkIndex).last("LIMIT 1"));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        KbChunkEntity chunk = new KbChunkEntity();
        chunk.setOrganizationId(organizationId);
        chunk.setKbId(kbId);
        chunk.setDocumentId(docId);
        chunk.setChunkIndex(Math.max(doc.getTotalChunks(), last == null ? 0 : last.getChunkIndex() + 1));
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
        changed(kb, docId, actorId);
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
        KbBaseEntity kb = kbBaseService.lockCurrent(organizationId, kbId);
        KbChunkEntity chunk = chunkDao.selectById(chunkId);
        if (chunk == null || !kbId.equals(chunk.getKbId()) || !organizationId.equals(chunk.getOrganizationId())) {
            throw DenApiException.notFound("分块不存在");
        }
        requirePublished(kb, chunk.getDocumentId());
        String previousQuestion = chunk.getQuestion();
        String previousTitle = chunk.getSectionTitle();
        String previousContent = chunk.getContent();
        Boolean previousEnabled = chunk.getEnabled();
        if (body.containsKey("question")) {
            chunk.setQuestion(trimToNull(asString(body.get("question"))));
        }
        if (body.containsKey("content")) {
            String content = trimToNull(asString(body.get("content")));
            if (content == null) {
                throw DenApiException.badRequest("empty_chunk_content", "分块正文不能为空");
            }
            chunk.setContent(content);
            chunk.setCharCount(content.length());
        }
        if (body.containsKey("sectionTitle")) {
            chunk.setSectionTitle(trimToNull(asString(body.get("sectionTitle"))));
        }
        if (body.containsKey("enabled") && body.get("enabled") instanceof Boolean b) {
            chunk.setEnabled(b);
        }
        boolean textChanged = !java.util.Objects.equals(previousTitle, chunk.getSectionTitle())
                || !java.util.Objects.equals(previousQuestion, chunk.getQuestion()) || !previousContent.equals(chunk.getContent());
        if (!textChanged && previousEnabled.equals(chunk.getEnabled())) return toChunkVo(chunk);
        if (textChanged) {
            chunk.setSearchText(buildSearchText(chunk.getChunkType(), chunk.getSectionTitle(), chunk.getQuestion(), chunk.getContent()));
        }
        chunk.setUpdateUserId(actorId);
        chunk.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        var update = new LambdaUpdateWrapper<KbChunkEntity>().eq(KbChunkEntity::getId, chunkId);
        if (chunk.getQuestion() == null) update.set(KbChunkEntity::getQuestion, null);
        if (chunk.getSectionTitle() == null) update.set(KbChunkEntity::getSectionTitle, null);
        if (textChanged) {
            chunk.setEmbeddingDim(null);
            update.setSql("embedding = NULL, embedding_dim = NULL");
        }
        chunkDao.update(chunk, update);

        if (textChanged) {
            tryVectorizeChunk(kb, chunk);
            chunk = chunkDao.selectById(chunkId);
        }
        changed(kb, chunk.getDocumentId(), actorId);
        return toChunkVo(chunk);
    }

    /**
     * 删除单条分块并刷新文档统计。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteChunk(String organizationId, Long kbId, Long chunkId, String actor) {
        var kb = kbBaseService.lockCurrent(organizationId, kbId);
        KbChunkEntity chunk = chunkDao.selectById(chunkId);
        if (chunk == null || !kbId.equals(chunk.getKbId()) || !organizationId.equals(chunk.getOrganizationId())) {
            return;
        }
        Long docId = chunk.getDocumentId();
        var doc = requirePublished(kb, docId);
        chunkDao.deleteById(chunkId);
        refreshDocumentStats(doc);
        changed(kb, docId, actor);
    }

    /**
     * 更换 Embedding 模型后一键重建指定知识库全部活跃分块的向量。
     */
    public Map<String, Object> reindexKb(String organizationId, Long kbId, String actorId) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        if (!"active".equals(kb.getStatus())) throw DenApiException.conflict("kb_archived", "知识库已归档");
        var docs = documentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getOrganizationId, organizationId).eq(KbDocumentEntity::getKbId, kbId)
                .apply("deleted_flag = FALSE").ne(KbDocumentEntity::getStatus, "failed"));
        if (docs.stream().anyMatch(doc -> !storage.available(doc))) {
            throw DenApiException.conflict("source_unavailable", "请等待入库完成并核对原件后再重建");
        }
        if (docs.isEmpty()) return Map.of("kbId", kbId.toString(), "totalChunks", 0, "vectorizedChunks", 0);
        List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getKbId, kbId)
                .eq(KbChunkEntity::getOrganizationId, organizationId)
                .in(KbChunkEntity::getDocumentId, docs.stream().map(KbDocumentEntity::getId).toList())
                .apply("enabled = TRUE"));
        Map<Long, float[]> vectors = new LinkedHashMap<>();
        if (StringUtils.hasText(kb.getEmbeddingProviderId()) && StringUtils.hasText(kb.getEmbeddingModel())) {
            long values = 0;
            for (KbChunkEntity chunk : chunks) {
                float[] vector = embedding(kb, chunk).orElseThrow(() ->
                        DenApiException.conflict("index_incomplete", "向量重建未完成，原索引未变更"));
                values += vector.length;
                if (values > 16L * 1024 * 1024) throw DenApiException.conflict("index_too_large", "超出单次重建容量");
                vectors.put(chunk.getId(), vector);
            }
        }
        transactions.executeWithoutResult(status -> {
            var locked = kbBaseService.lockKb(organizationId, kbId, kb.getRevision());
            Integer dimension = vectors.isEmpty() ? null : vectors.values().iterator().next().length;
            if (vectors.values().stream().anyMatch(v -> v.length != dimension)) {
                throw DenApiException.conflict("dimension_changed", "向量维度不一致，原索引未变更");
            }
            vectorStore.clearKbEmbeddings(kbId);
            kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>().eq(KbBaseEntity::getId, kbId)
                    .set(KbBaseEntity::getEmbeddingDim, dimension));
            vectors.forEach(vectorStore::upsertEmbedding);
            docs.forEach(this::refreshDocumentStats);
            changed(locked, null, actorId);
            auditLogService.record(organizationId, actorId, "kb.reindex", "knowledge_base", kbId.toString(),
                    Map.of("revision", locked.getRevision() + 1, "vectorizedChunks", vectors.size()));
        });
        return Map.of("kbId", String.valueOf(kbId), "totalChunks", chunks.size(), "vectorizedChunks", vectors.size());
    }

    /** 暂存分块不对员工开放，全部写完后由发布事务切换状态。 */
    private void processDocumentContent(KbBaseEntity kb, KbDocumentEntity doc, String actorId) {
        List<KbParsedChunk> parsed = storage.index(doc);
        doc.setStatus("indexing");
        doc.setTotalChunks(parsed.size());
        doc.setProcessedChunks(0);
        if (documentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>().eq(KbDocumentEntity::getId, doc.getId())
                .apply("deleted_flag = FALSE").eq(KbDocumentEntity::getStatus, "parsing")
                .set(KbDocumentEntity::getStatus, "indexing").set(KbDocumentEntity::getTotalChunks, parsed.size())) != 1) {
            throw DenApiException.conflict("stale_ingestion", "处理已终止");
        }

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
                    if (stageEmbedding(kb, chunk)) {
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
                if (stageEmbedding(kb, chunk)) {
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

    /** 按当前库配置请求向量，不在此处变更共享状态。 */
    private Optional<float[]> embedding(KbBaseEntity kb, KbChunkEntity chunk) {
        if (!StringUtils.hasText(kb.getEmbeddingProviderId()) || !StringUtils.hasText(kb.getEmbeddingModel())) {
            return Optional.empty();
        }
        return embeddingClient.embed(
                KbEmbeddingClient.Context.ingest(kb.getOrganizationId(), kb.getId()),
                kb.getEmbeddingProviderId(), kb.getEmbeddingModel(), chunk.getSearchText());
    }

    /** 暂存件只记录本次索引的维度，不提前修改已发布库。 */
    private boolean stageEmbedding(KbBaseEntity kb, KbChunkEntity chunk) {
        var vector = embedding(kb, chunk);
        if (vector.isEmpty()) return false;
        int dimension = vector.get().length;
        if (kb.getEmbeddingDim() != null && kb.getEmbeddingDim() != dimension) {
            throw DenApiException.conflict("dimension_changed", "向量维度已变化，请先重建索引");
        }
        kb.setEmbeddingDim(dimension);
        vectorStore.upsertEmbedding(chunk.getId(), vector.get());
        return true;
    }

    /** 已生效分块单件更新时与库维度一并提交。 */
    private boolean tryVectorizeChunk(KbBaseEntity kb, KbChunkEntity chunk) {
        var vector = embedding(kb, chunk);
        if (vector.isEmpty()) return false;
        confirmDimension(kb, vector.get().length);
        vectorStore.upsertEmbedding(chunk.getId(), vector.get());
        return true;
    }

    /** 在持有库锁时校验首次发布和并发入库的维度。 */
    private void confirmDimension(KbBaseEntity kb, int dimension) {
        if (kb.getEmbeddingDim() == null) {
            kb.setEmbeddingDim(dimension);
            kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                    .eq(KbBaseEntity::getId, kb.getId())
                    .set(KbBaseEntity::getEmbeddingDim, dimension));
        } else if (kb.getEmbeddingDim() != dimension) {
            throw DenApiException.conflict("dimension_changed", "向量维度已变化，请先重建索引");
        }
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

    private Map<String, Object> toDocumentVo(KbDocumentEntity doc) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", String.valueOf(doc.getId()));
        vo.put("docNo", doc.getDocNo());
        vo.put("sourceVersion", doc.getDocNo());
        vo.put("replacesDocumentId", doc.getReplacesDocumentId() == null ? null : doc.getReplacesDocumentId().toString());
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
