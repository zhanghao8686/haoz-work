package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.dao.KbMetricDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbMetricEntity;
import com.haoz.openwork.den.module.kb.store.KbGraphStore;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.lab1024.sa.base.module.support.serialnumber.constant.SerialNumberIdEnum;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 4 层语义图谱抽取、上下文归一化去重、人工纠偏与企业指标库治理服务。
 * <p>
 * 4 层结构：L1 业务域 (domain) -> L2 文档条款 (document) -> L3 业务实体与指标 (metric_entity) -> L4 物理表字段 (table_column)。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbGraphMetricService {

    private static final Pattern METRIC_KEYWORD_PATTERN = Pattern.compile(
            "([\\u4e00-\\u9fa5]{2,12}(?:销售额|营收|收入|毛利率|净利率|转化率|留存率|客单价|回款率|退货率|报销上限|补贴标准|审批时效|达成率|同比|环比))");

    private final KbBaseService kbBaseService;
    private final KbIngestionService kbIngestionService;
    private final KbBaseDao kbBaseDao;
    private final KbDocumentDao documentDao;
    private final KbChunkDao chunkDao;
    private final KbMetricDao metricDao;
    private final KbGraphStore graphStore;
    private final KbEmbeddingClient embeddingClient;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    @PostConstruct
    public void registerDocumentCleanupHook() {
        // 闭环缺口 1：删改文档时联动清理对应 L2 文档节点与关联边
        kbIngestionService.registerDocumentChangeListener(graphStore::cleanupDocumentNodes);
    }

    /**
     * 一键抽取指定知识库的 4 层语义图谱并自动提炼候选业务指标（draft）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> extractGraphAndMetrics(
            String organizationId, Long kbId, String actorId, String actorName) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        updateGraphStatus(kbId, "building");

        List<KbDocumentEntity> docs = documentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getKbId, kbId)
                .apply("deleted_flag = FALSE")
                .eq(KbDocumentEntity::getStatus, "ready")
                .orderByAsc(KbDocumentEntity::getId));

        if (docs.isEmpty()) {
            updateGraphStatus(kbId, "idle");
            return Map.of("kbId", String.valueOf(kbId), "graphStatus", "idle", "nodeCount", 0, "edgeCount", 0, "metricsCreated", 0);
        }

        // 先加载已有 L1/L3 词表用于上下文归一化
        KbGraphStore.GraphData existing = graphStore.getFullGraph(kbId);
        List<String> existingDomains = existing.nodes().stream()
                .filter(n -> Integer.valueOf(1).equals(n.getLayer()))
                .map(KbGraphNodeEntity::getName)
                .distinct()
                .toList();
        List<String> existingMetrics = existing.nodes().stream()
                .filter(n -> Integer.valueOf(3).equals(n.getLayer()))
                .map(KbGraphNodeEntity::getName)
                .distinct()
                .toList();

        // 默认业务域（L1）
        String defaultDomain = kb.getName().replaceAll("库$", "").trim();
        if (defaultDomain.isEmpty()) {
            defaultDomain = "企业核心业务域";
        }
        Long defaultDomainNodeId = graphStore.upsertNode(
                organizationId, kbId, 1, "domain", defaultDomain, kb.getDescription(), null, actorId);

        int metricsCreated = 0;
        Map<String, Long> metricNodeMap = new LinkedHashMap<>();

        for (KbDocumentEntity doc : docs) {
            Long docNodeId = graphStore.upsertNode(
                    organizationId, kbId, 2, "document", doc.getFileName(),
                    "文档编号 " + doc.getDocNo() + "（" + doc.getChunkCount() + " 分块）",
                    String.valueOf(doc.getId()), actorId);
            graphStore.upsertEdge(organizationId, kbId, defaultDomainNodeId, docNodeId,
                    "contains", "知识库归属文档", new BigDecimal("1.00"), actorId);

            List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                    .eq(KbChunkEntity::getDocumentId, doc.getId())
                    .apply("enabled = TRUE")
                    .orderByAsc(KbChunkEntity::getChunkIndex)
                    .last("LIMIT 12"));

            String docDigest = buildDocDigest(doc, chunks);
            ExtractedDocGraph extracted = extractWithLlmOrRules(
                    organizationId, kb.getQaModelAlias(), doc, chunks, docDigest, existingDomains, existingMetrics);

            Long domainNodeId = defaultDomainNodeId;
            if (StringUtils.hasText(extracted.domainName()) && !extracted.domainName().equals(defaultDomain)) {
                domainNodeId = graphStore.upsertNode(
                        organizationId, kbId, 1, "domain", extracted.domainName(), "从文档提炼的业务域", null, actorId);
                graphStore.upsertEdge(organizationId, kbId, domainNodeId, docNodeId,
                        "contains", "文档归属业务域", new BigDecimal("0.95"), actorId);
            }

            List<Long> docMetricNodeIds = new ArrayList<>();
            for (ExtractedMetric item : extracted.metrics()) {
                Long metricId = upsertCandidateMetric(organizationId, kbId, doc.getId(),
                        StringUtils.hasText(extracted.domainName()) ? extracted.domainName() : defaultDomain,
                        item, actorId, actorName);
                if (metricId != null) {
                    metricsCreated++;
                }
                Long mNodeId = graphStore.upsertNode(
                        organizationId, kbId, 3, "metric_entity", item.name(),
                        item.definition(), metricId != null ? String.valueOf(metricId) : null, actorId);
                graphStore.upsertEdge(organizationId, kbId, docNodeId, mNodeId,
                        "defines", item.evidence(), new BigDecimal("0.92"), actorId);
                docMetricNodeIds.add(mNodeId);
                metricNodeMap.put(item.name(), mNodeId);
            }

            // 建立同文档或跨文档指标之间的依赖/关联边
            for (ExtractedRelation rel : extracted.relations()) {
                Long src = metricNodeMap.get(rel.source());
                Long tgt = metricNodeMap.get(rel.target());
                if (src != null && tgt != null && !src.equals(tgt)) {
                    graphStore.upsertEdge(organizationId, kbId, src, tgt,
                            normalizeRelationType(rel.relationType()), rel.evidence(), new BigDecimal("0.85"), actorId);
                }
            }
            if (docMetricNodeIds.size() >= 2) {
                for (int i = 0; i < docMetricNodeIds.size() - 1; i++) {
                    graphStore.upsertEdge(organizationId, kbId, docMetricNodeIds.get(i), docMetricNodeIds.get(i + 1),
                            "relates_to", "同文档共现指标/实体（" + doc.getFileName() + "）", new BigDecimal("0.75"), actorId);
                }
            }
        }

        // 将已绑定物理表的指标自动同步为 L4 table_column 节点及 maps_to 边
        syncApprovedMetricTableNodes(organizationId, kbId, actorId);

        updateGraphStatus(kbId, "ready");
        KbGraphStore.GraphData finalGraph = graphStore.getFullGraph(kbId);
        auditLogService.record(organizationId, actorId, "kb.graph.extract", "knowledge_base", String.valueOf(kbId),
                Map.of("nodes", finalGraph.nodes().size(), "edges", finalGraph.edges().size(), "metricsCreated", metricsCreated));

        return Map.of(
                "kbId", String.valueOf(kbId),
                "graphStatus", "ready",
                "nodeCount", finalGraph.nodes().size(),
                "edgeCount", finalGraph.edges().size(),
                "metricsCreated", metricsCreated);
    }

    /**
     * 查询知识库 4 层语义图谱（支持按关键词走 PG WITH RECURSIVE 3~4 跳子图高亮）。
     */
    public Map<String, Object> getGraph(String organizationId, Long kbId, String keyword, Integer maxHops) {
        KbBaseEntity kb = kbBaseService.requireKbInOrg(organizationId, kbId);
        KbGraphStore.GraphData data = StringUtils.hasText(keyword)
                ? graphStore.querySubgraphByKeyword(kbId, keyword.trim(), maxHops != null ? maxHops : 3)
                : graphStore.getFullGraph(kbId);

        Set<Long> seedSet = new LinkedHashSet<>(data.seedNodeIds());
        List<Map<String, Object>> nodes = data.nodes().stream().map(n -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", String.valueOf(n.getId()));
            m.put("layer", n.getLayer());
            m.put("nodeType", n.getNodeType());
            m.put("name", n.getName());
            m.put("description", n.getDescription());
            m.put("refId", n.getRefId());
            m.put("isSeed", seedSet.contains(n.getId()));
            return m;
        }).toList();

        List<Map<String, Object>> edges = data.edges().stream().map(e -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", String.valueOf(e.getId()));
            m.put("source", String.valueOf(e.getSourceNodeId()));
            m.put("target", String.valueOf(e.getTargetNodeId()));
            m.put("relationType", e.getRelationType());
            m.put("evidence", e.getEvidence());
            m.put("weight", e.getWeight());
            return m;
        }).toList();

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("kbId", String.valueOf(kbId));
        resp.put("kbName", kb.getName());
        resp.put("graphStatus", kb.getGraphStatus());
        resp.put("keyword", keyword);
        resp.put("nodes", nodes);
        resp.put("edges", edges);
        return resp;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createManualNode(String organizationId, Long kbId, Map<String, Object> body, String actorId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        int layer = body.get("layer") instanceof Number n ? Math.max(1, Math.min(4, n.intValue())) : 3;
        String nodeType = switch (layer) {
            case 1 -> "domain";
            case 2 -> "document";
            case 4 -> "table_column";
            default -> "metric_entity";
        };
        String name = trimToNull(asString(body.get("name")));
        if (name == null) {
            throw DenApiException.badRequest("invalid_node_name", "节点名称不能为空");
        }
        Long id = graphStore.upsertNode(organizationId, kbId, layer, nodeType, name,
                trimToNull(asString(body.get("description"))), trimToNull(asString(body.get("refId"))), actorId);
        return Map.of("id", String.valueOf(id), "layer", layer, "nodeType", nodeType, "name", name);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteNode(String organizationId, Long kbId, Long nodeId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        graphStore.deleteNode(kbId, nodeId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createManualEdge(String organizationId, Long kbId, Map<String, Object> body, String actorId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        Long sourceId = parseLong(body.get("sourceNodeId"));
        Long targetId = parseLong(body.get("targetNodeId"));
        if (sourceId == null || targetId == null || sourceId.equals(targetId)) {
            throw DenApiException.badRequest("invalid_edge", "请选择不同的起点与终点节点");
        }
        String relType = normalizeRelationType(asString(body.get("relationType")));
        Long id = graphStore.upsertEdge(organizationId, kbId, sourceId, targetId, relType,
                trimToNull(asString(body.get("evidence"))), new BigDecimal("1.00"), actorId);
        return Map.of("id", String.valueOf(id), "source", String.valueOf(sourceId), "target", String.valueOf(targetId), "relationType", relType);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteEdge(String organizationId, Long kbId, Long edgeId) {
        kbBaseService.requireKbInOrg(organizationId, kbId);
        graphStore.deleteEdge(kbId, edgeId);
    }

    // ==================== 企业指标库 CRUD 与审校发布 ====================

    public List<Map<String, Object>> listMetrics(String organizationId, Long kbId, String status, String keyword) {
        LambdaQueryWrapper<KbMetricEntity> wrapper = new LambdaQueryWrapper<KbMetricEntity>()
                .eq(KbMetricEntity::getOrganizationId, organizationId)
                .apply("deleted_flag = FALSE")
                .orderByDesc(KbMetricEntity::getUpdateTime);
        if (kbId != null) {
            wrapper.eq(KbMetricEntity::getKbId, kbId);
        }
        if (StringUtils.hasText(status) && !"all".equalsIgnoreCase(status)) {
            wrapper.eq(KbMetricEntity::getStatus, status.trim());
        }
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase(Locale.ROOT) : null;
        List<Map<String, Object>> res = new ArrayList<>();
        for (KbMetricEntity m : metricDao.selectList(wrapper)) {
            if (kw != null) {
                boolean hit = (m.getName() != null && m.getName().toLowerCase(Locale.ROOT).contains(kw))
                        || (m.getCode() != null && m.getCode().toLowerCase(Locale.ROOT).contains(kw))
                        || (m.getMetricNo() != null && m.getMetricNo().toLowerCase(Locale.ROOT).contains(kw))
                        || (m.getDefinition() != null && m.getDefinition().toLowerCase(Locale.ROOT).contains(kw));
                if (!hit) {
                    continue;
                }
            }
            res.add(toMetricVo(m));
        }
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createMetric(String organizationId, Map<String, Object> body, String actorId, String actorName) {
        String name = trimToNull(asString(body.get("name")));
        String definition = trimToNull(asString(body.get("definition")));
        if (name == null || definition == null) {
            throw DenApiException.badRequest("invalid_metric", "指标名称与业务口径不能为空");
        }
        String code = normalizeMetricCode(asString(body.get("code")), name);
        Long kbId = parseLong(body.get("kbId"));

        KbMetricEntity m = new KbMetricEntity();
        m.setMetricNo(kbBaseService.nextBusinessNo(SerialNumberIdEnum.KB_METRIC_NO, "MTR"));
        m.setOrganizationId(organizationId);
        m.setKbId(kbId);
        m.setName(name);
        m.setCode(code);
        m.setAliasesJson(normalizeAliasesJson(body.get("aliases")));
        m.setDomainName(trimToNull(asString(body.get("domainName"))));
        m.setDefinition(definition);
        m.setFormulaExpr(trimToNull(asString(body.get("formulaExpr"))));
        m.setDimensionsJson(toJsonString(body.get("dimensions"), "[]"));
        m.setDatasourceId(parseLong(body.get("datasourceId")));
        m.setTableName(trimToNull(asString(body.get("tableName"))));
        m.setColumnMappingJson(toJsonString(body.get("columnMapping"), "{}"));
        m.setSourceDocIdsJson(toJsonString(body.get("sourceDocIds"), "[]"));
        m.setStatus(normalizeMetricStatus(asString(body.get("status"))));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        m.setCreateUserId(actorId);
        m.setCreateUserName(actorName);
        m.setCreateTime(now);
        m.setUpdateUserId(actorId);
        m.setUpdateUserName(actorName);
        m.setUpdateTime(now);
        m.setDeletedFlag(false);

        metricDao.insert(m);
        Long id = m.getId();
        syncSingleMetricToGraphL4(m, actorId);
        auditLogService.record(organizationId, actorId, "kb.metric.create", "kb_metric", String.valueOf(id),
                Map.of("metricNo", m.getMetricNo(), "name", m.getName(), "code", m.getCode()));
        return toMetricVo(metricDao.selectById(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateMetric(
            String organizationId, Long metricId, Map<String, Object> body, String actorId, String actorName) {
        KbMetricEntity m = requireMetricInOrg(organizationId, metricId);
        if (body.containsKey("name")) {
            String name = trimToNull(asString(body.get("name")));
            if (name != null) m.setName(name);
        }
        if (body.containsKey("code")) {
            String code = trimToNull(asString(body.get("code")));
            if (code != null) m.setCode(normalizeMetricCode(code, m.getName()));
        }
        if (body.containsKey("aliases")) {
            m.setAliasesJson(normalizeAliasesJson(body.get("aliases")));
        }
        if (body.containsKey("domainName")) m.setDomainName(trimToNull(asString(body.get("domainName"))));
        if (body.containsKey("definition")) {
            String def = trimToNull(asString(body.get("definition")));
            if (def != null) m.setDefinition(def);
        }
        if (body.containsKey("formulaExpr")) m.setFormulaExpr(trimToNull(asString(body.get("formulaExpr"))));
        if (body.containsKey("dimensions")) m.setDimensionsJson(toJsonString(body.get("dimensions"), "[]"));
        if (body.containsKey("datasourceId")) m.setDatasourceId(parseLong(body.get("datasourceId")));
        if (body.containsKey("tableName")) m.setTableName(trimToNull(asString(body.get("tableName"))));
        if (body.containsKey("columnMapping")) m.setColumnMappingJson(toJsonString(body.get("columnMapping"), "{}"));
        if (body.containsKey("status")) m.setStatus(normalizeMetricStatus(asString(body.get("status"))));
        m.setUpdateUserId(actorId);
        m.setUpdateUserName(actorName);
        m.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));

        metricDao.updateById(m);
        syncSingleMetricToGraphL4(m, actorId);
        return toMetricVo(metricDao.selectById(metricId));
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateMetricStatus(
            String organizationId, Long metricId, String status, String actorId, String actorName) {
        KbMetricEntity m = requireMetricInOrg(organizationId, metricId);
        m.setStatus(normalizeMetricStatus(status));
        m.setUpdateUserId(actorId);
        m.setUpdateUserName(actorName);
        m.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        metricDao.updateById(m);
        syncSingleMetricToGraphL4(m, actorId);
        auditLogService.record(organizationId, actorId, "kb.metric.status", "kb_metric", String.valueOf(metricId),
                Map.of("metricNo", m.getMetricNo(), "status", m.getStatus()));
        return toMetricVo(metricDao.selectById(metricId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteMetric(String organizationId, Long metricId, String actorId, String actorName) {
        requireMetricInOrg(organizationId, metricId);
        metricDao.update(null, new LambdaUpdateWrapper<KbMetricEntity>()
                .eq(KbMetricEntity::getId, metricId)
                .eq(KbMetricEntity::getOrganizationId, organizationId)
                .setSql("deleted_flag = TRUE")
                .set(KbMetricEntity::getStatus, "archived")
                .set(KbMetricEntity::getUpdateUserId, actorId)
                .set(KbMetricEntity::getUpdateUserName, actorName)
                .set(KbMetricEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private void syncApprovedMetricTableNodes(String organizationId, Long kbId, String actorId) {
        List<KbMetricEntity> metrics = metricDao.selectList(new LambdaQueryWrapper<KbMetricEntity>()
                .eq(KbMetricEntity::getOrganizationId, organizationId)
                .eq(KbMetricEntity::getKbId, kbId)
                .apply("deleted_flag = FALSE"));
        for (KbMetricEntity m : metrics) {
            syncSingleMetricToGraphL4(m, actorId);
        }
    }

    private void syncSingleMetricToGraphL4(KbMetricEntity m, String actorId) {
        if (m.getKbId() == null || !StringUtils.hasText(m.getTableName())) {
            return;
        }
        Long mNodeId = graphStore.upsertNode(
                m.getOrganizationId(), m.getKbId(), 3, "metric_entity",
                m.getName(), m.getDefinition(), String.valueOf(m.getId()), actorId);
        String ref = (m.getDatasourceId() != null ? m.getDatasourceId() + ":" : "") + m.getTableName();
        Long tNodeId = graphStore.upsertNode(
                m.getOrganizationId(), m.getKbId(), 4, "table_column",
                m.getTableName(), "公式：" + (m.getFormulaExpr() != null ? m.getFormulaExpr() : "待配置"), ref, actorId);
        graphStore.upsertEdge(m.getOrganizationId(), m.getKbId(), mNodeId, tNodeId,
                "maps_to", "指标绑定物理表：" + m.getTableName(), new BigDecimal("1.00"), actorId);
    }

    private Long upsertCandidateMetric(
            String organizationId, Long kbId, Long docId, String domainName,
            ExtractedMetric item, String actorId, String actorName) {
        String code = normalizeMetricCode(item.code(), item.name());
        KbMetricEntity existing = metricDao.selectOne(new LambdaQueryWrapper<KbMetricEntity>()
                .eq(KbMetricEntity::getOrganizationId, organizationId)
                .eq(KbMetricEntity::getCode, code)
                .apply("deleted_flag = FALSE")
                .last("LIMIT 1"));
        if (existing != null) {
            return existing.getId();
        }
        KbMetricEntity m = new KbMetricEntity();
        m.setMetricNo(kbBaseService.nextBusinessNo(SerialNumberIdEnum.KB_METRIC_NO, "MTR"));
        m.setOrganizationId(organizationId);
        m.setKbId(kbId);
        m.setName(item.name());
        m.setCode(code);
        m.setAliasesJson("[]");
        m.setDomainName(domainName);
        m.setDefinition(item.definition());
        m.setFormulaExpr(item.formulaExpr());
        m.setDimensionsJson(toJsonString(item.dimensions(), "[]"));
        m.setColumnMappingJson("{}");
        m.setSourceDocIdsJson("[" + docId + "]");
        m.setStatus("draft");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        m.setCreateUserId(actorId);
        m.setCreateUserName(actorName);
        m.setCreateTime(now);
        m.setUpdateUserId(actorId);
        m.setUpdateUserName(actorName);
        m.setUpdateTime(now);
        m.setDeletedFlag(false);
        metricDao.insert(m);
        return m.getId();
    }

    private ExtractedDocGraph extractWithLlmOrRules(
            String organizationId,
            String modelAlias,
            KbDocumentEntity doc,
            List<KbChunkEntity> chunks,
            String docDigest,
            List<String> existingDomains,
            List<String> existingMetrics) {
        String systemPrompt = "你是企业知识图谱与业务指标提炼专家。请从给定文档摘要中提炼："
                + "1) domainName（所属业务域，优先复用已有业务域：" + existingDomains + "）；"
                + "2) metrics（业务指标/关键实体数组，每项含 name, code, definition, formulaExpr, dimensions, evidence，优先复用已有名称：" + existingMetrics + "）；"
                + "3) relations（指标间关系数组，每项含 source, target, relationType(depends_on/relates_to), evidence）。"
                + "仅输出合法 JSON 对象，不要输出任何额外解释。";
        Optional<String> llmRaw = embeddingClient.extract(organizationId, doc.getKbId(),
                com.haoz.openwork.gateway.api.GatewayInferenceFacade.Purpose.GRAPH, modelAlias, systemPrompt, docDigest);
        if (llmRaw.isPresent()) {
            try {
                String json = extractJsonObject(llmRaw.get());
                JsonNode root = objectMapper.readTree(json);
                String domain = trimToNull(root.path("domainName").asText(null));
                List<ExtractedMetric> metrics = new ArrayList<>();
                if (root.path("metrics").isArray()) {
                    for (JsonNode n : root.path("metrics")) {
                        String name = trimToNull(n.path("name").asText(null));
                        String def = trimToNull(n.path("definition").asText(null));
                        if (name != null && def != null) {
                            List<String> dims = new ArrayList<>();
                            if (n.path("dimensions").isArray()) {
                                n.path("dimensions").forEach(d -> {
                                    if (StringUtils.hasText(d.asText())) dims.add(d.asText().trim());
                                });
                            }
                            metrics.add(new ExtractedMetric(
                                    name,
                                    trimToNull(n.path("code").asText(null)),
                                    def,
                                    trimToNull(n.path("formulaExpr").asText(null)),
                                    dims,
                                    trimToNull(n.path("evidence").asText("来源文档：" + doc.getFileName()))));
                        }
                    }
                }
                List<ExtractedRelation> relations = new ArrayList<>();
                if (root.path("relations").isArray()) {
                    for (JsonNode r : root.path("relations")) {
                        String s = trimToNull(r.path("source").asText(null));
                        String t = trimToNull(r.path("target").asText(null));
                        if (s != null && t != null) {
                            relations.add(new ExtractedRelation(
                                    s, t, r.path("relationType").asText("relates_to"),
                                    r.path("evidence").asText("模型提炼关联")));
                        }
                    }
                }
                if (!metrics.isEmpty()) {
                    return new ExtractedDocGraph(domain, metrics, relations);
                }
            } catch (Exception ex) {
                log.debug("图谱提取结果不可用，回退本地规则");
            }
        }
        return extractByRules(doc, chunks);
    }

    /**
     * 无模型或降级时的确定性规则抽取：从文档章节与正文识别业务指标/规范实体与公式。
     */
    private ExtractedDocGraph extractByRules(KbDocumentEntity doc, List<KbChunkEntity> chunks) {
        Map<String, ExtractedMetric> found = new LinkedHashMap<>();
        for (KbChunkEntity c : chunks) {
            String text = c.getContent() != null ? c.getContent() : "";
            Matcher m = METRIC_KEYWORD_PATTERN.matcher(text);
            while (m.find() && found.size() < 6) {
                String name = m.group(1).trim();
                if (!found.containsKey(name)) {
                    String snippet = text.length() > 180 ? text.substring(0, 180) + "..." : text;
                    found.put(name, new ExtractedMetric(
                            name, null, snippet, null, List.of("月份", "大区"),
                            "摘自 " + doc.getFileName() + (c.getSectionTitle() != null ? " · " + c.getSectionTitle() : "")));
                }
            }
            if (found.size() < 3 && StringUtils.hasText(c.getSectionTitle())) {
                String sec = c.getSectionTitle().replaceAll("^[#\\d.\\s、第章节]+", "").trim();
                if (sec.length() >= 2 && sec.length() <= 24 && !found.containsKey(sec)) {
                    String snippet = text.length() > 180 ? text.substring(0, 180) + "..." : text;
                    found.put(sec, new ExtractedMetric(
                            sec, null, snippet, null, List.of(),
                            "摘自 " + doc.getFileName() + " · " + c.getSectionTitle()));
                }
            }
        }
        if (found.isEmpty()) {
            String baseName = doc.getFileName().replaceAll("\\.[^.]+$", "");
            found.put(baseName + "核心规则", new ExtractedMetric(
                    baseName + "核心规则", null, "来源于文档 " + doc.getFileName() + " 的业务规范",
                    null, List.of(), "摘自 " + doc.getFileName()));
        }
        return new ExtractedDocGraph(null, new ArrayList<>(found.values()), List.of());
    }

    private String buildDocDigest(KbDocumentEntity doc, List<KbChunkEntity> chunks) {
        StringBuilder sb = new StringBuilder("文档名称：").append(doc.getFileName()).append("\n");
        for (KbChunkEntity c : chunks) {
            if (sb.length() > 3200) break;
            if (StringUtils.hasText(c.getSectionTitle())) {
                sb.append("## ").append(c.getSectionTitle()).append("\n");
            }
            sb.append(c.getContent()).append("\n\n");
        }
        return sb.toString();
    }

    private void updateGraphStatus(Long kbId, String status) {
        kbBaseDao.update(null, new LambdaUpdateWrapper<KbBaseEntity>()
                .eq(KbBaseEntity::getId, kbId)
                .set(KbBaseEntity::getGraphStatus, status)
                .set(KbBaseEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private KbMetricEntity requireMetricInOrg(String organizationId, Long metricId) {
        KbMetricEntity m = metricDao.selectById(metricId);
        if (m == null || Boolean.TRUE.equals(m.getDeletedFlag()) || !organizationId.equals(m.getOrganizationId())) {
            throw DenApiException.notFound("指标不存在");
        }
        return m;
    }

    private Map<String, Object> toMetricVo(KbMetricEntity m) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", String.valueOf(m.getId()));
        vo.put("metricNo", m.getMetricNo());
        vo.put("kbId", m.getKbId() != null ? String.valueOf(m.getKbId()) : null);
        vo.put("name", m.getName());
        vo.put("code", m.getCode());
        vo.put("aliases", parseJson(m.getAliasesJson(), List.of()));
        vo.put("domainName", m.getDomainName());
        vo.put("definition", m.getDefinition());
        vo.put("formulaExpr", m.getFormulaExpr());
        vo.put("dimensions", parseJson(m.getDimensionsJson(), List.of()));
        vo.put("datasourceId", m.getDatasourceId() != null ? String.valueOf(m.getDatasourceId()) : null);
        vo.put("tableName", m.getTableName());
        vo.put("columnMapping", parseJson(m.getColumnMappingJson(), Map.of()));
        vo.put("sourceDocIds", parseJson(m.getSourceDocIdsJson(), List.of()));
        vo.put("status", m.getStatus());
        vo.put("createUserName", m.getCreateUserName());
        vo.put("updateTime", m.getUpdateTime() != null ? m.getUpdateTime().toInstant().toString() : null);
        return vo;
    }

    private Object parseJson(String raw, Object fallback) {
        if (!StringUtils.hasText(raw)) return fallback;
        try {
            return objectMapper.readValue(raw, new TypeReference<Object>() {});
        } catch (Exception ex) {
            return fallback;
        }
    }

    private String normalizeAliasesJson(Object raw) {
        List<String> list = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object o : items) {
                String t = trimToNull(asString(o));
                if (t != null && !list.contains(t)) {
                    list.add(t);
                }
            }
        } else if (raw instanceof String s && StringUtils.hasText(s)) {
            for (String part : s.split("[,，、]")) {
                String t = trimToNull(part);
                if (t != null && !list.contains(t)) {
                    list.add(t);
                }
            }
        }
        return toJsonString(list, "[]");
    }

    private String toJsonString(Object raw, String fallback) {
        if (raw == null) return fallback;
        if (raw instanceof String s) return StringUtils.hasText(s) ? s : fallback;
        try {
            return objectMapper.writeValueAsString(raw);
        } catch (Exception ex) {
            return fallback;
        }
    }

    private String normalizeMetricCode(String rawCode, String name) {
        String candidate = trimToNull(rawCode);
        if (candidate != null) {
            String clean = candidate.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
            if (!clean.isEmpty()) {
                return clean.length() > 80 ? clean.substring(0, 80) : clean;
            }
        }
        return "mtr_" + Integer.toHexString(name.hashCode());
    }

    private String normalizeMetricStatus(String raw) {
        if ("approved".equalsIgnoreCase(raw)) return "approved";
        if ("archived".equalsIgnoreCase(raw)) return "archived";
        return "draft";
    }

    private String normalizeRelationType(String raw) {
        if (raw == null) return "relates_to";
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "contains", "defines", "depends_on", "relates_to", "maps_to" -> raw.trim().toLowerCase(Locale.ROOT);
            default -> "relates_to";
        };
    }

    private String extractJsonObject(String text) {
        int s = text.indexOf('{');
        int e = text.lastIndexOf('}');
        return (s >= 0 && e > s) ? text.substring(s, e + 1) : text;
    }

    private Long parseLong(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number n) return n.longValue();
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return null;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private String trimToNull(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }

    private record ExtractedDocGraph(String domainName, List<ExtractedMetric> metrics, List<ExtractedRelation> relations) {}

    private record ExtractedMetric(String name, String code, String definition, String formulaExpr, List<String> dimensions, String evidence) {}

    private record ExtractedRelation(String source, String target, String relationType, String evidence) {}
}
