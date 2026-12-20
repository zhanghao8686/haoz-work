package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenKnowledgeFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.kb.dao.KbAccessDao;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbAccessEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.parser.KbDocumentParser;
import com.haoz.openwork.den.module.kb.store.KbDocumentStorage;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.lab1024.sa.base.module.support.serialnumber.constant.SerialNumberIdEnum;
import net.lab1024.sa.base.module.support.serialnumber.service.SerialNumberService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 企业知识库主实体、权限预过滤规则与分块预览核心服务。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbBaseService implements DenKnowledgeFacade {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final AtomicLong FALLBACK_SEQ = new AtomicLong(1);

    private final KbBaseDao kbBaseDao;
    private final KbAccessDao kbAccessDao;
    private final KbDocumentDao kbDocumentDao;
    private final KbChunkDao kbChunkDao;
    private final KbDocumentParser documentParser;
    private final KbDocumentStorage storage;
    private final DenAuditLogService auditLogService;
    private final DenOrganizationFacade organizations;
    private final KbRevocationService revocations;
    private final ObjectProvider<SerialNumberService> serialNumberServiceProvider;

    /**
     * 复用 SmartAdmin 发号器生成唯一业务编号（异常时自动回退本地序列确保测试和弱依赖场景不阻断）。
     */
    public String nextBusinessNo(SerialNumberIdEnum enumType, String prefix) {
        try {
            SerialNumberService svc = serialNumberServiceProvider.getIfAvailable();
            if (svc != null) {
                String generated = svc.generate(enumType);
                if (StringUtils.hasText(generated)) {
                    return generated;
                }
            }
        } catch (Exception ex) {
            log.warn("SerialNumberService unavailable for {}, using fallback: {}", enumType, ex.getMessage());
        }
        return prefix + LocalDate.now().format(DAY_FMT)
                + String.format("%04d", FALLBACK_SEQ.getAndIncrement() % 10000);
    }

    /**
     * 查询组织内全部活跃知识库（含文档数、分块数与权限摘要）。
     */
    public List<Map<String, Object>> listKbsForAdmin(String organizationId, String keyword, String visibility) {
        LambdaQueryWrapper<KbBaseEntity> wrapper = new LambdaQueryWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getOrganizationId, organizationId)
                .apply("deleted_flag = FALSE")
                .orderByDesc(KbBaseEntity::getUpdateTime);
        if (StringUtils.hasText(visibility) && !"all".equalsIgnoreCase(visibility)) {
            wrapper.eq(KbBaseEntity::getVisibility, visibility.trim());
        }
        List<KbBaseEntity> all = kbBaseDao.selectList(wrapper);
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;

        List<Long> kbIds = all.stream().map(KbBaseEntity::getId).toList();
        Map<Long, List<KbAccessEntity>> accessMap = new HashMap<>();
        Map<Long, Integer> docCountMap = new HashMap<>();
        Map<Long, Integer> chunkCountMap = new HashMap<>();

        if (!kbIds.isEmpty()) {
            for (KbAccessEntity acc : kbAccessDao.selectList(
                    new LambdaQueryWrapper<KbAccessEntity>().eq(KbAccessEntity::getOrganizationId, organizationId)
                            .in(KbAccessEntity::getKbId, kbIds))) {
                accessMap.computeIfAbsent(acc.getKbId(), k -> new ArrayList<>()).add(acc);
            }
            for (KbDocumentEntity doc : kbDocumentDao.selectList(
                    new LambdaQueryWrapper<KbDocumentEntity>()
                            .eq(KbDocumentEntity::getOrganizationId, organizationId)
                            .in(KbDocumentEntity::getKbId, kbIds)
                            .apply("deleted_flag = FALSE"))) {
                docCountMap.merge(doc.getKbId(), 1, Integer::sum);
                chunkCountMap.merge(doc.getKbId(), doc.getChunkCount() != null ? doc.getChunkCount() : 0, Integer::sum);
            }
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (KbBaseEntity kb : all) {
            if (kw != null) {
                boolean match = (kb.getName() != null && kb.getName().toLowerCase().contains(kw))
                        || (kb.getKbNo() != null && kb.getKbNo().toLowerCase().contains(kw))
                        || (kb.getDescription() != null && kb.getDescription().toLowerCase().contains(kw));
                if (!match) {
                    continue;
                }
            }
            rows.add(toAdminKbVo(kb, accessMap.getOrDefault(kb.getId(), List.of()),
                    docCountMap.getOrDefault(kb.getId(), 0),
                    chunkCountMap.getOrDefault(kb.getId(), 0)));
        }
        return rows;
    }

    /**
     * 创建知识库并写入权限规则与审计日志。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createKb(String organizationId, Map<String, Object> body, String actorId, String actorName) {
        organizations.lockPolicy(organizationId, false);
        String name = trimToNull(asString(body.get("name")));
        if (name == null || name.length() > 100) {
            throw DenApiException.badRequest("invalid_kb_name", "知识库名称长度需在 1~100 字符之间");
        }
        var audience = new KbAudience("restricted", Set.of(), Set.of())
                .change(body, organizations.listOrganizationMembers(organizationId));
        if (body.containsKey("expectedRevision") && !"0".equals(asString(body.get("expectedRevision")))) {
            throw DenApiException.badRequest("invalid_revision", "新建知识库的期望修订号应为 0");
        }
        int chunkSize = clampInt(body.get("chunkSize"), 500, 100, 4000);
        int chunkOverlap = clampInt(body.get("chunkOverlap"), 80, 0, Math.min(500, chunkSize - 1));

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        KbBaseEntity kb = new KbBaseEntity();
        kb.setKbNo(nextBusinessNo(SerialNumberIdEnum.KB_NO, "KB"));
        kb.setOrganizationId(organizationId);
        kb.setName(name);
        kb.setDescription(trimToNull(asString(body.get("description"))));
        kb.setRevision(1L);
        kb.setVisibility(audience.visibility());
        kb.setChunkSize(chunkSize);
        kb.setChunkOverlap(chunkOverlap);
        kb.setChunkSeparator(trimToNull(asString(body.get("chunkSeparator"))));
        kb.setEmbeddingProviderId(trimToNull(asString(body.get("embeddingProviderId"))));
        kb.setEmbeddingModel(trimToNull(asString(body.get("embeddingModel"))));
        kb.setRerankProviderId(trimToNull(asString(body.get("rerankProviderId"))));
        kb.setRerankModel(trimToNull(asString(body.get("rerankModel"))));
        kb.setQaModelAlias(trimToNull(asString(body.get("qaModelAlias"))));
        kb.setGraphStatus("idle");
        kb.setMcpEnabled(body.get("mcpEnabled") == null || Boolean.TRUE.equals(body.get("mcpEnabled")));
        kb.setStatus("active");
        kb.setCreateUserId(actorId);
        kb.setCreateUserName(actorName);
        kb.setCreateTime(now);
        kb.setUpdateUserId(actorId);
        kb.setUpdateUserName(actorName);
        kb.setUpdateTime(now);
        kb.setDeletedFlag(false);
        kbBaseDao.insert(kb);

        List<KbAccessEntity> rules = replaceAccessRules(organizationId, kb.getId(), audience, actorId);
        auditLogService.record(organizationId, actorId, "kb.create", "knowledge_base", String.valueOf(kb.getId()),
                Map.of("requestId", UlidGenerator.nextId("req"), "revision", "1", "visibility", kb.getVisibility()));
        return toAdminKbVo(kb, rules, 0, 0);
    }

    /** 在一致视图内预览，不写规则、不占用下一版本。 */
    @Override
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String, Object> previewAccess(String organizationId, Map<String, Object> request) {
        if (!"access".equals(request.get("mode")) || !"kb".equals(request.get("kind"))) {
            throw DenApiException.badRequest("invalid_kind", "仅支持知识库授权预览");
        }
        long kbId = positiveId(request.get("id"));
        var kb = requireKbInOrg(organizationId, kbId);
        verifyRevision(kb, request.get("expectedRevision"));
        var current = KbAudience.from(kb.getVisibility(), rulesFor(organizationId, kbId));
        var members = organizations.listOrganizationMembers(organizationId);
        var next = current.change(request, members);
        return current.impact(kb.getStatus(), next, targetStatus(kb, request), members);
    }

    /** 锁定同组织当前版本，避免覆盖预览后其他人提交的修改。 */
    KbBaseEntity lockKb(String organizationId, Long kbId, Object expectedRevision) {
        var kb = lockCurrent(organizationId, kbId);
        verifyRevision(kb, expectedRevision);
        return kb;
    }

    /** 文档发布与授权变更按相同顺序先锁库，再检查目标文档。 */
    KbBaseEntity lockCurrent(String organizationId, Long kbId) {
        var kb = kbBaseDao.selectOne(new LambdaQueryWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getOrganizationId, organizationId).eq(KbBaseEntity::getId, kbId)
                .apply("deleted_flag = FALSE").last("FOR UPDATE"));
        if (kb == null) {
            throw DenApiException.notFound("知识库不存在或无权访问");
        }
        return kb;
    }

    /** 预览和保存共用同一版本判定。 */
    private void verifyRevision(KbBaseEntity kb, Object expected) {
        if (positiveId(expected) != kb.getRevision()) {
            throw DenApiException.conflict("revision_conflict", "知识库已更新，请刷新后重新确认");
        }
    }

    /** 标识与修订号必须是正整数，拒绝截断小数或溢出。 */
    private long positiveId(Object raw) {
        try {
            long value = Long.parseLong(String.valueOf(raw));
            if (value > 0) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // 统一处理缺失、非法和超范围值。
        }
        throw DenApiException.badRequest("invalid_revision", "请检查知识库编号和修订号");
    }

    /** 只接受当前支持的库级状态。 */
    private String targetStatus(KbBaseEntity kb, Map<String, Object> request) {
        String status = String.valueOf(request.getOrDefault("status", kb.getStatus()));
        if (!Set.of("active", "archived").contains(status)) {
            throw DenApiException.badRequest("invalid_status", "不支持的知识库状态");
        }
        return status;
    }

    /** 只读取该组织该库的授权。 */
    private List<KbAccessEntity> rulesFor(String organizationId, Long kbId) {
        return kbAccessDao.selectList(new LambdaQueryWrapper<KbAccessEntity>()
                .eq(KbAccessEntity::getOrganizationId, organizationId).eq(KbAccessEntity::getKbId, kbId));
    }

    /** 批量投影同一快照，按库主键排序，不按成员重复查库或按更新时间排序。 */
    @Override
    public Map<String, List<Grant>> inventory(String organizationId, List<DenOrganizationFacade.MemberDetail> members) {
        var bases = kbBaseDao.selectList(new LambdaQueryWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getOrganizationId, organizationId).eq(KbBaseEntity::getStatus, "active")
                .apply("deleted_flag = FALSE").orderByAsc(KbBaseEntity::getId));
        var grants = kbAccessDao.selectList(new LambdaQueryWrapper<KbAccessEntity>()
                        .eq(KbAccessEntity::getOrganizationId, organizationId))
                .stream().collect(java.util.stream.Collectors.groupingBy(KbAccessEntity::getKbId));
        Map<String, List<Grant>> result = new HashMap<>();
        for (var kb : bases) {
            var audience = KbAudience.from(kb.getVisibility(), grants.getOrDefault(kb.getId(), List.of()));
            for (var member : members) {
                var sources = audience.sources(member.status(), member.userId(), member.role());
                if (!sources.isEmpty()) {
                    result.computeIfAbsent(member.memberId(), ignored -> new ArrayList<>())
                            .add(new Grant(kb.getId().toString(), kb.getName(), kb.getRevision().toString(), sources));
                }
            }
        }
        return result;
    }

    /**
     * 更新知识库配置与访问权限。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateKb(
            String organizationId, Long kbId, Map<String, Object> body, String actorId, String actorName) {
        organizations.lockPolicy(organizationId, true);
        KbBaseEntity kb = lockKb(organizationId, kbId, body.get("expectedRevision"));
        var rules = rulesFor(organizationId, kbId);
        var current = KbAudience.from(kb.getVisibility(), rules);
        var members = organizations.listOrganizationMembers(organizationId);
        var next = current.change(body, members);
        String oldStatus = kb.getStatus();
        var before = toAdminKbVo(kb, rules, 0, 0);
        kb.setStatus(targetStatus(kb, body));
        kb.setVisibility(next.visibility());
        String name = trimToNull(asString(body.get("name")));
        if (name != null) {
            if (name.length() > 100) {
                throw DenApiException.badRequest("invalid_kb_name", "知识库名称不能超过 100 字符");
            }
            kb.setName(name);
        }
        if (body.containsKey("description")) {
            kb.setDescription(trimToNull(asString(body.get("description"))));
        }
        if (body.containsKey("chunkSize")) {
            kb.setChunkSize(clampInt(body.get("chunkSize"), kb.getChunkSize(), 100, 4000));
        }
        if (body.containsKey("chunkOverlap")) {
            kb.setChunkOverlap(clampInt(body.get("chunkOverlap"), kb.getChunkOverlap(), 0, Math.min(500, kb.getChunkSize() - 1)));
        }
        if (body.containsKey("chunkSeparator")) {
            kb.setChunkSeparator(trimToNull(asString(body.get("chunkSeparator"))));
        }
        if (body.containsKey("embeddingProviderId")) {
            kb.setEmbeddingProviderId(trimToNull(asString(body.get("embeddingProviderId"))));
        }
        if (body.containsKey("embeddingModel")) {
            kb.setEmbeddingModel(trimToNull(asString(body.get("embeddingModel"))));
        }
        if (body.containsKey("rerankProviderId")) {
            kb.setRerankProviderId(trimToNull(asString(body.get("rerankProviderId"))));
        }
        if (body.containsKey("rerankModel")) {
            kb.setRerankModel(trimToNull(asString(body.get("rerankModel"))));
        }
        if (body.containsKey("qaModelAlias")) {
            kb.setQaModelAlias(trimToNull(asString(body.get("qaModelAlias"))));
        }
        if (body.containsKey("mcpEnabled") && body.get("mcpEnabled") instanceof Boolean b) {
            kb.setMcpEnabled(b);
        }
        if (!current.equals(next) || !before.equals(toAdminKbVo(kb, rules, 0, 0))) {
            before.put("visibility", kb.getVisibility());
            boolean accessOnly = before.equals(toAdminKbVo(kb, rules, 0, 0));
            if (!current.equals(next)) {
                rules = replaceAccessRules(organizationId, kbId, next, actorId);
            }
            kb.setRevision(Math.addExact(kb.getRevision(), 1));
            kb.setUpdateUserId(actorId);
            kb.setUpdateUserName(actorName);
            kb.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
            kbBaseDao.updateById(kb);
            var impact = current.impact(oldStatus, next, kb.getStatus(), members);
            var lost = members.stream().filter(m -> !current.sources(oldStatus, m.userId(), m.role()).isEmpty()
                    && next.sources(kb.getStatus(), m.userId(), m.role()).isEmpty())
                    .map(DenOrganizationFacade.MemberDetail::userId).toList();
            revocations.lost(organizationId, kbId, "archived".equals(kb.getStatus()) ? null : lost, actorId);
            if (accessOnly) revocations.retain(organizationId, kbId, kb.getRevision());
            auditLogService.record(organizationId, actorId, "kb.update", "knowledge_base", String.valueOf(kbId),
                    Map.of("requestId", UlidGenerator.nextId("req"), "revision", kb.getRevision().toString(),
                            "status", kb.getStatus(), "visibility", kb.getVisibility(), "impact", impact));
        }

        Long docCount = kbDocumentDao.selectCount(new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getKbId, kbId)
                .apply("deleted_flag = FALSE"));
        Long chunkCount = kbChunkDao.selectCount(new LambdaQueryWrapper<KbChunkEntity>()
                .eq(KbChunkEntity::getKbId, kbId));
        return toAdminKbVo(kb, rules, docCount.intValue(), chunkCount.intValue());
    }

    /** 兼容旧后台删除路径，但必须提交已确认的修订。 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteAtRevision(String organizationId, Long kbId, Object revision, String actorId, String actorName) {
        organizations.lockPolicy(organizationId, true);
        lockKb(organizationId, kbId, revision);
        deleteKb(organizationId, kbId, actorId, actorName);
    }

    /**
     * 逻辑删除知识库并清理权限与分块数据。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteKb(String organizationId, Long kbId, String actorId, String actorName) {
        organizations.lockPolicy(organizationId, true);
        KbBaseEntity kb = lockCurrent(organizationId, kbId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getId, kbId)
                .setSql("deleted_flag = TRUE")
                .setSql("revision = revision + 1")
                .set(KbBaseEntity::getStatus, "archived")
                .set(KbBaseEntity::getUpdateUserId, actorId)
                .set(KbBaseEntity::getUpdateUserName, actorName)
                .set(KbBaseEntity::getUpdateTime, now));
        kbDocumentDao.update(null, new LambdaUpdateWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getKbId, kbId)
                .setSql("deleted_flag = TRUE")
                .set(KbDocumentEntity::getUpdateTime, now));
        kbChunkDao.delete(new LambdaQueryWrapper<KbChunkEntity>().eq(KbChunkEntity::getKbId, kbId));
        kbAccessDao.delete(new LambdaQueryWrapper<KbAccessEntity>().eq(KbAccessEntity::getKbId, kbId));

        revocations.lost(organizationId, kbId, null, actorId);
        auditLogService.record(organizationId, actorId, "kb.delete", "knowledge_base", String.valueOf(kbId),
                Map.of("requestId", UlidGenerator.nextId("req"), "revision", String.valueOf(kb.getRevision() + 1)));
    }

    /**
     * 纯内存分块预览（不落库、不调用 Embedding，最多返回前 10 个分块）。
     */
    public Map<String, Object> previewChunks(
            String organizationId,
            Long kbId,
            String fileName,
            byte[] bytes,
            Integer chunkSize,
            Integer chunkOverlap,
            String separator) {
        KbBaseEntity kb = requireKbInOrg(organizationId, kbId);
        int effectiveSize = chunkSize != null ? chunkSize : kb.getChunkSize();
        int effectiveOverlap = chunkOverlap != null ? chunkOverlap : kb.getChunkOverlap();
        String effectiveSep = separator != null ? separator : kb.getChunkSeparator();

        List<KbParsedChunk> all = documentParser.parseAndChunk(fileName, bytes, effectiveSize, effectiveOverlap, effectiveSep);
        List<KbParsedChunk> preview = all.size() > 10 ? all.subList(0, 10) : all;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fileName", fileName);
        result.put("totalChunks", all.size());
        result.put("previewCount", preview.size());
        result.put("chunkSize", effectiveSize);
        result.put("chunkOverlap", effectiveOverlap);
        result.put("chunks", preview);
        return result;
    }

    /**
     * 权限预过滤（Pre-filtering）：计算当前成员在指定组织内有权限访问的活跃知识库 ID 列表。
     * 显式范围须全部有权，角色以当前成员记录为准，不使用旧请求中缓存的角色。
     */
    public List<Long> resolveAuthorizedKbIds(
            String organizationId, String userId, String memberRole, List<Long> requestedKbIds, boolean mcpOnly) {
        var member = organizations.requireActiveMembership(organizationId, userId);
        if ((requestedKbIds != null && (requestedKbIds.isEmpty() || requestedKbIds.stream().anyMatch(id -> id == null || id < 1)
                || requestedKbIds.stream().distinct().count() != requestedKbIds.size()))
                || organizations.managedWork(organizationId) == DenOrganizationFacade.ManagedWork.DISABLED) {
            return List.of();
        }
        LambdaQueryWrapper<KbBaseEntity> kbQuery = new LambdaQueryWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getOrganizationId, organizationId)
                .apply("deleted_flag = FALSE")
                .eq(KbBaseEntity::getStatus, "active")
                .in(requestedKbIds != null, KbBaseEntity::getId, requestedKbIds);
        if (mcpOnly) {
            kbQuery.apply("mcp_enabled = TRUE");
        }
        List<KbBaseEntity> activeKbs = kbBaseDao.selectList(kbQuery);
        if (activeKbs.isEmpty()) {
            return List.of();
        }

        var grants = kbAccessDao.selectList(new LambdaQueryWrapper<KbAccessEntity>()
                        .eq(KbAccessEntity::getOrganizationId, organizationId)
                        .in(KbAccessEntity::getSubjectId, userId, member.getRole()))
                .stream().collect(java.util.stream.Collectors.groupingBy(KbAccessEntity::getKbId));
        var allowed = activeKbs.stream()
                .filter(kb -> !KbAudience.from(kb.getVisibility(), grants.getOrDefault(kb.getId(), List.of()))
                        .sources(kb.getStatus(), userId, member.getRole()).isEmpty())
                .map(KbBaseEntity::getId).sorted().toList();
        return requestedKbIds == null || allowed.containsAll(requestedKbIds) ? allowed : List.of();
    }

    /**
     * 查询当前员工有权限访问的知识库列表（客户端展示用）。
     */
    public List<Map<String, Object>> listAuthorizedKbsForClient(String organizationId, String userId, String memberRole) {
        List<Long> allowedIds = resolveAuthorizedKbIds(organizationId, userId, memberRole, null, false);
        if (allowedIds.isEmpty()) {
            return List.of();
        }
        List<KbBaseEntity> kbs = kbBaseDao.selectList(new LambdaQueryWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getOrganizationId, organizationId)
                .eq(KbBaseEntity::getStatus, "active").apply("deleted_flag = FALSE")
                .in(KbBaseEntity::getId, allowedIds)
                .orderByDesc(KbBaseEntity::getUpdateTime));
        Map<Long, Integer> docCounts = new HashMap<>();
        for (KbDocumentEntity doc : kbDocumentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getOrganizationId, organizationId)
                .in(KbDocumentEntity::getKbId, allowedIds)
                .apply("deleted_flag = FALSE")
                .eq(KbDocumentEntity::getStatus, "ready"))) {
            if (storage.available(doc)) docCounts.merge(doc.getKbId(), 1, Integer::sum);
        }
        List<Map<String, Object>> res = new ArrayList<>();
        for (KbBaseEntity kb : kbs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", String.valueOf(kb.getId()));
            item.put("kbNo", kb.getKbNo());
            item.put("name", kb.getName());
            item.put("description", kb.getDescription());
            item.put("visibility", kb.getVisibility());
            item.put("docCount", docCounts.getOrDefault(kb.getId(), 0));
            item.put("updateTime", kb.getUpdateTime() != null ? kb.getUpdateTime().toInstant().toString() : null);
            res.add(item);
        }
        return res;
    }

    /** 只返回组织内已存在的库修订。 */
    @Override
    public String revision(String organizationId, long kbId) {
        return requireKbInOrg(organizationId, kbId).getRevision().toString();
    }

    /** 不暴露其他组织资料的存在性。 */
    public KbBaseEntity requireKbInOrg(String organizationId, Long kbId) {
        KbBaseEntity kb = kbBaseDao.selectById(kbId);
        if (kb == null || Boolean.TRUE.equals(kb.getDeletedFlag()) || !organizationId.equals(kb.getOrganizationId())) {
            throw DenApiException.notFound("知识库不存在或无权访问");
        }
        return kb;
    }

    /** 仅当规范化后的规则变化时替换。 */
    private List<KbAccessEntity> replaceAccessRules(String organizationId, Long kbId, KbAudience audience, String actorId) {
        kbAccessDao.delete(new LambdaQueryWrapper<KbAccessEntity>()
                .eq(KbAccessEntity::getOrganizationId, organizationId).eq(KbAccessEntity::getKbId, kbId));
        List<KbAccessEntity> inserted = new ArrayList<>();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        for (String role : audience.roles()) {
            KbAccessEntity rule = new KbAccessEntity();
            rule.setOrganizationId(organizationId);
            rule.setKbId(kbId);
            rule.setSubjectType("role");
            rule.setSubjectId(role);
            rule.setCreateUserId(actorId);
            rule.setCreateTime(now);
            rule.setUpdateUserId(actorId);
            rule.setUpdateTime(now);
            kbAccessDao.insert(rule);
            inserted.add(rule);
        }
        for (String memberId : audience.userIds()) {
            KbAccessEntity rule = new KbAccessEntity();
            rule.setOrganizationId(organizationId);
            rule.setKbId(kbId);
            rule.setSubjectType("member");
            rule.setSubjectId(memberId);
            rule.setCreateUserId(actorId);
            rule.setCreateTime(now);
            rule.setUpdateUserId(actorId);
            rule.setUpdateTime(now);
            kbAccessDao.insert(rule);
            inserted.add(rule);
        }
        return inserted;
    }

    private Map<String, Object> toAdminKbVo(KbBaseEntity kb, List<KbAccessEntity> rules, int docCount, int chunkCount) {
        List<String> roles = rules.stream()
                .filter(r -> "role".equals(r.getSubjectType()))
                .map(KbAccessEntity::getSubjectId)
                .toList();
        List<String> memberIds = rules.stream()
                .filter(r -> "member".equals(r.getSubjectType()))
                .map(KbAccessEntity::getSubjectId)
                .toList();

        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", String.valueOf(kb.getId()));
        vo.put("kbNo", kb.getKbNo());
        vo.put("name", kb.getName());
        vo.put("description", kb.getDescription());
        vo.put("visibility", kb.getVisibility());
        vo.put("revision", kb.getRevision().toString());
        vo.put("userIds", memberIds);
        vo.put("roles", roles);
        vo.put("memberIds", memberIds);
        vo.put("chunkSize", kb.getChunkSize());
        vo.put("chunkOverlap", kb.getChunkOverlap());
        vo.put("chunkSeparator", kb.getChunkSeparator());
        vo.put("embeddingProviderId", kb.getEmbeddingProviderId());
        vo.put("embeddingModel", kb.getEmbeddingModel());
        vo.put("embeddingDim", kb.getEmbeddingDim());
        vo.put("rerankProviderId", kb.getRerankProviderId());
        vo.put("rerankModel", kb.getRerankModel());
        vo.put("qaModelAlias", kb.getQaModelAlias());
        vo.put("graphStatus", kb.getGraphStatus());
        vo.put("mcpEnabled", Boolean.TRUE.equals(kb.getMcpEnabled()));
        vo.put("status", kb.getStatus());
        vo.put("docCount", docCount);
        vo.put("chunkCount", chunkCount);
        vo.put("createUserName", kb.getCreateUserName());
        vo.put("createTime", kb.getCreateTime() != null ? kb.getCreateTime().toInstant().toString() : null);
        vo.put("updateTime", kb.getUpdateTime() != null ? kb.getUpdateTime().toInstant().toString() : null);
        return vo;
    }

    private int clampInt(Object raw, int defaultVal, int min, int max) {
        if (raw instanceof Number n) {
            return Math.max(min, Math.min(max, n.intValue()));
        }
        return defaultVal;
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
}
