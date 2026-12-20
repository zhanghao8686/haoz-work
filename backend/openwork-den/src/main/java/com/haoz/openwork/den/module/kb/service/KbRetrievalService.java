package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;
import com.haoz.openwork.den.module.kb.store.KbGraphStore;
import com.haoz.openwork.den.module.kb.store.KbVectorStore;
import com.haoz.openwork.den.module.kb.store.KbDocumentStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 权限预过滤混合检索服务（pgvector 语义检索 + pg_trgm 中文关键词检索 + RRF 融合 + 可选外部 Rerank）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Service
@RequiredArgsConstructor
public class KbRetrievalService {

    private static final double RRF_K = 60.0;
    private static final double GRAPH_RRF_WEIGHT = 0.85;
    private static final Pattern TERM_PATTERN = Pattern.compile("[A-Za-z0-9_.-]{2,}|[\\u4e00-\\u9fa5]{2,}");

    private final KbBaseService kbBaseService;
    private final KbBaseDao kbBaseDao;
    private final KbChunkDao chunkDao;
    private final KbDocumentDao documentDao;
    private final KbDocumentStorage storage;
    private final KbGraphStore graphStore;
    private final KbEmbeddingClient embeddingClient;
    private final KbVectorStore vectorStore;

    /**
     * 成员侧检索：严格按组织 + 角色 + 成员 ID 预过滤有权限的知识库后执行混合召回。
     */
    public Map<String, Object> searchForMember(
            String organizationId,
            String userId,
            String memberRole,
            String query,
            List<Long> requestedKbIds,
            int topK,
            boolean mcpOnly) {
        List<Long> authorizedIds = kbBaseService.resolveAuthorizedKbIds(
                organizationId, userId, memberRole, requestedKbIds, mcpOnly);
        return executeRetrieval(organizationId, authorizedIds, query, topK, "hybrid",
                KbEmbeddingClient.Context.search(organizationId, userId, authorizedIds));
    }

    /**
     * 管理员后台召回命中测试：支持指定检索模式（hybrid / vector / keyword）并展示各路打分明细。
     */
    public Map<String, Object> hitTestForAdmin(
            String organizationId,
            List<Long> kbIds,
            String query,
            int topK,
            String mode) {
        return hitTestForAdmin(organizationId, kbIds, query, topK, mode, null);
    }

    /** 无后台操作员的内部检查仅运行本地检索。 */
    public Map<String, Object> hitTestForAdmin(String organizationId, List<Long> kbIds, String query,
                                               int topK, String mode, String operator) {
        List<Long> targetIds;
        if (kbIds != null && !kbIds.isEmpty()) {
            targetIds = kbIds.stream()
                    .filter(id -> {
                        KbBaseEntity kb = kbBaseDao.selectById(id);
                        return kb != null && !Boolean.TRUE.equals(kb.getDeletedFlag())
                                && organizationId.equals(kb.getOrganizationId());
                    })
                    .toList();
        } else {
            targetIds = kbBaseDao.selectList(new LambdaQueryWrapper<KbBaseEntity>()
                            .eq(KbBaseEntity::getOrganizationId, organizationId)
                            .apply("deleted_flag = FALSE")
                            .eq(KbBaseEntity::getStatus, "active"))
                    .stream()
                    .map(KbBaseEntity::getId)
                    .toList();
        }
        String safeMode = StringUtils.hasText(mode) ? mode.trim().toLowerCase() : "hybrid";
        return executeRetrieval(organizationId, targetIds, query, topK, safeMode,
                operator != null && operator.matches("admin:[0-9]+")
                        ? KbEmbeddingClient.Context.search(organizationId, operator, targetIds) : null);
    }

    private Map<String, Object> executeRetrieval(
            String organizationId, List<Long> authorizedKbIds, String query, int topK, String mode,
            KbEmbeddingClient.Context context) {
        int safeTopK = Math.max(1, Math.min(20, topK <= 0 ? 5 : topK));
        String cleanedQuery = query == null ? "" : query.trim();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("query", cleanedQuery);
        response.put("topK", safeTopK);

        if (authorizedKbIds.isEmpty() || cleanedQuery.isEmpty()) {
            response.put("retrievalMode", "empty");
            response.put("graphEnhanced", false);
            response.put("graphPaths", List.of());
            response.put("hits", List.of());
            return response;
        }

        int recallLimit = Math.max(safeTopK * 4, 20);
        List<KbBaseEntity> targetKbs = kbBaseDao.selectList(
                new LambdaQueryWrapper<KbBaseEntity>().in(KbBaseEntity::getId, authorizedKbIds));

        // 1. 向量检索路（按不同 embeddingProvider + model 分组查询，天然支持不同维度知识库共存）
        List<Map<String, Object>> vectorRows = new ArrayList<>();
        boolean usedVector = false;
        if (!"keyword".equals(mode) && context != null) {
            Map<String, List<KbBaseEntity>> modelGroups = new LinkedHashMap<>();
            for (KbBaseEntity kb : targetKbs) {
                if (StringUtils.hasText(kb.getEmbeddingProviderId()) && StringUtils.hasText(kb.getEmbeddingModel())) {
                    String key = kb.getEmbeddingProviderId() + "::" + kb.getEmbeddingModel();
                    modelGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(kb);
                }
            }
            for (List<KbBaseEntity> group : modelGroups.values()) {
                KbBaseEntity sample = group.get(0);
                Optional<float[]> qVec = embeddingClient.embed(
                        context, sample.getEmbeddingProviderId(), sample.getEmbeddingModel(), cleanedQuery);
                if (qVec.isPresent()) {
                    usedVector = true;
                    List<Long> groupKbIds = group.stream().map(KbBaseEntity::getId).toList();
                    vectorRows.addAll(vectorStore.searchByVector(organizationId, groupKbIds, qVec.get(), recallLimit));
                }
            }
            vectorRows.sort(Comparator.comparingDouble((Map<String, Object> m) -> toDouble(m.get("vectorScore"))).reversed());
        }

        // 2. 中文关键词检索路（pg_trgm + 多词项匹配，无向量时独立兜底）
        List<String> terms = extractTerms(cleanedQuery);
        List<Map<String, Object>> keywordRows = List.of();
        if (!"vector".equals(mode) || !usedVector) {
            keywordRows = vectorStore.searchByKeyword(organizationId, authorizedKbIds, cleanedQuery, terms, recallLimit);
        }

        // 2.5 GraphRAG 第 3 路：仅对已构建图谱（graph_status = 'ready'）的授权库自动触发 2 跳子图扩展
        GraphRecallResult graphRecall = recallByGraphSubgraph(organizationId, targetKbs, cleanedQuery, terms);

        // 3. 三路 RRF 倒数排名融合（向量 + 关键词 + 图谱 2 跳关联）
        Map<Long, CandidateHit> merged = new LinkedHashMap<>();
        for (int i = 0; i < vectorRows.size(); i++) {
            Map<String, Object> row = vectorRows.get(i);
            Long id = toLong(row.get("id"));
            CandidateHit hit = merged.computeIfAbsent(id, k -> CandidateHit.fromRow(row));
            hit.vectorScore = toDouble(row.get("vectorScore"));
            hit.vectorRank = i + 1;
            hit.rrfScore += 1.0 / (RRF_K + hit.vectorRank);
        }
        for (int i = 0; i < keywordRows.size(); i++) {
            Map<String, Object> row = keywordRows.get(i);
            Long id = toLong(row.get("id"));
            CandidateHit hit = merged.computeIfAbsent(id, k -> CandidateHit.fromRow(row));
            hit.keywordScore = toDouble(row.get("keywordScore"));
            hit.keywordRank = i + 1;
            hit.rrfScore += 1.0 / (RRF_K + hit.keywordRank);
        }
        for (int i = 0; i < graphRecall.rows().size(); i++) {
            Map<String, Object> row = graphRecall.rows().get(i);
            Long id = toLong(row.get("id"));
            CandidateHit hit = merged.computeIfAbsent(id, k -> CandidateHit.fromRow(row));
            hit.graphScore = toDouble(row.get("graphScore"));
            hit.graphRank = i + 1;
            hit.rrfScore += GRAPH_RRF_WEIGHT / (RRF_K + hit.graphRank);
        }

        Map<Long, Boolean> verified = new LinkedHashMap<>();
        merged.values().removeIf(hit -> !verified.computeIfAbsent(hit.documentId, id -> {
            var doc = documentDao.selectById(id);
            return doc != null && organizationId.equals(doc.getOrganizationId())
                    && authorizedKbIds.contains(doc.getKbId()) && storage.available(doc);
        }));
        List<CandidateHit> ranked = new ArrayList<>(merged.values());
        ranked.sort(Comparator.comparingDouble((CandidateHit h) -> h.rrfScore).reversed()
                .thenComparingDouble((CandidateHit h) -> h.vectorScore + h.keywordScore).reversed());

        List<CandidateHit> topCandidates = ranked.size() > recallLimit ? ranked.subList(0, recallLimit) : ranked;

        // 4. 可选外部 Rerank 精排
        KbBaseEntity rerankKb = targetKbs.stream()
                .filter(k -> StringUtils.hasText(k.getRerankProviderId()) && StringUtils.hasText(k.getRerankModel()))
                .findFirst()
                .orElse(null);
        boolean usedRerank = false;
        if (context != null && !"keyword".equals(mode) && targetKbs.size() == 1 && rerankKb != null && !topCandidates.isEmpty()) {
            List<String> docTexts = topCandidates.stream()
                    .map(h -> "qa".equals(h.chunkType) && StringUtils.hasText(h.question)
                            ? h.question + "\n" + h.content
                            : h.content)
                    .toList();
            Optional<Map<Integer, Double>> rerankScores = embeddingClient.rerank(
                    context, rerankKb.getRerankProviderId(), rerankKb.getRerankModel(), cleanedQuery, docTexts);
            if (rerankScores.isPresent()) {
                usedRerank = true;
                for (Map.Entry<Integer, Double> entry : rerankScores.get().entrySet()) {
                    int idx = entry.getKey();
                    if (idx >= 0 && idx < topCandidates.size()) {
                        topCandidates.get(idx).rerankScore = entry.getValue();
                    }
                }
                topCandidates.sort(Comparator.comparingDouble((CandidateHit h) -> h.rerankScore != null ? h.rerankScore : 0.0).reversed());
            }
        }

        List<Map<String, Object>> hits = new ArrayList<>();
        int limit = Math.min(safeTopK, topCandidates.size());
        for (int i = 0; i < limit; i++) {
            hits.add(topCandidates.get(i).toMap(i + 1));
        }

        boolean graphEnhanced = !graphRecall.rows().isEmpty() || !graphRecall.paths().isEmpty();
        String actualMode = usedVector
                ? (usedRerank ? "hybrid_rerank" : (graphEnhanced ? "hybrid_graph" : "hybrid"))
                : (graphEnhanced ? "keyword_graph" : "keyword_only");
        response.put("retrievalMode", actualMode);
        response.put("graphEnhanced", graphEnhanced);
        response.put("graphPaths", graphRecall.paths());
        response.put("hits", hits);
        return response;
    }

    /**
     * GraphRAG 第 3 路召回：仅针对 graph_status = 'ready' 的授权知识库执行 2 跳递归 CTE 扩展，
     * 找出跨文档关联的 L2 文档分块并生成可读关联路径（未建图谱时自动跳过、零额外延迟）。
     */
    private GraphRecallResult recallByGraphSubgraph(
            String organizationId, List<KbBaseEntity> targetKbs, String cleanedQuery, List<String> terms) {
        List<KbBaseEntity> readyKbs = targetKbs.stream()
                .filter(k -> "ready".equalsIgnoreCase(k.getGraphStatus()))
                .toList();
        if (readyKbs.isEmpty()) {
            return new GraphRecallResult(List.of(), List.of());
        }
        List<String> searchKeywords = new ArrayList<>();
        if (terms != null && !terms.isEmpty()) {
            searchKeywords.addAll(terms.stream().limit(5).toList());
        } else if (StringUtils.hasText(cleanedQuery)) {
            searchKeywords.add(cleanedQuery);
        }
        if (searchKeywords.isEmpty()) {
            return new GraphRecallResult(List.of(), List.of());
        }

        List<Map<String, Object>> graphRows = new ArrayList<>();
        Set<String> pathSet = new LinkedHashSet<>();

        for (KbBaseEntity kb : readyKbs) {
            Map<Long, KbGraphNodeEntity> nodeMap = new LinkedHashMap<>();
            Map<Long, KbGraphEdgeEntity> edgeMap = new LinkedHashMap<>();
            for (String kw : searchKeywords) {
                KbGraphStore.GraphData sub = graphStore.querySubgraphByKeyword(kb.getId(), kw, 2);
                if (sub == null || sub.nodes() == null || sub.nodes().isEmpty()) {
                    continue;
                }
                for (KbGraphNodeEntity n : sub.nodes()) {
                    nodeMap.putIfAbsent(n.getId(), n);
                }
                if (sub.edges() != null) {
                    for (KbGraphEdgeEntity e : sub.edges()) {
                        edgeMap.putIfAbsent(e.getId(), e);
                    }
                }
            }
            if (nodeMap.isEmpty()) {
                continue;
            }
            // 组装人类可读的跨文档/实体关联路径（最多 5 条）
            for (KbGraphEdgeEntity edge : edgeMap.values()) {
                if (pathSet.size() >= 5) {
                    break;
                }
                KbGraphNodeEntity src = nodeMap.get(edge.getSourceNodeId());
                KbGraphNodeEntity tgt = nodeMap.get(edge.getTargetNodeId());
                if (src != null && tgt != null) {
                    pathSet.add(src.getName() + " → " + relationLabel(edge.getRelationType()) + " → " + tgt.getName());
                }
            }
            // 收集 2 跳子图触达的 L2 文档 ID，拉取对应已启用分块参与三路 RRF 融合
            Set<Long> docIds = new LinkedHashSet<>();
            for (KbGraphNodeEntity node : nodeMap.values()) {
                if (Integer.valueOf(2).equals(node.getLayer()) && StringUtils.hasText(node.getRefId())) {
                    try {
                        docIds.add(Long.parseLong(node.getRefId().trim()));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            if (docIds.isEmpty()) {
                continue;
            }
            Map<Long, KbDocumentEntity> docMap = new LinkedHashMap<>();
            for (KbDocumentEntity doc : documentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>()
                    .in(KbDocumentEntity::getId, docIds)
                    .eq(KbDocumentEntity::getKbId, kb.getId())
                    .apply("deleted_flag = FALSE"))) {
                docMap.put(doc.getId(), doc);
            }
            if (docMap.isEmpty()) {
                continue;
            }
            List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                    .eq(KbChunkEntity::getOrganizationId, organizationId)
                    .eq(KbChunkEntity::getKbId, kb.getId())
                    .in(KbChunkEntity::getDocumentId, docMap.keySet())
                    .apply("enabled = TRUE")
                    .orderByAsc(KbChunkEntity::getChunkIndex)
                    .last("LIMIT 10"));
            int rankIdx = 0;
            for (KbChunkEntity c : chunks) {
                KbDocumentEntity doc = docMap.get(c.getDocumentId());
                if (doc == null) {
                    continue;
                }
                rankIdx++;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", c.getId());
                row.put("kbId", kb.getId());
                row.put("kbName", kb.getName());
                row.put("documentId", c.getDocumentId());
                row.put("fileName", doc.getFileName());
                row.put("chunkIndex", c.getChunkIndex());
                row.put("chunkType", c.getChunkType());
                row.put("sectionTitle", c.getSectionTitle());
                row.put("pageNumber", c.getPageNumber());
                row.put("question", c.getQuestion());
                row.put("content", c.getContent());
                row.put("graphScore", Math.max(0.5, 1.0 - rankIdx * 0.05));
                graphRows.add(row);
            }
        }
        return new GraphRecallResult(graphRows, new ArrayList<>(pathSet));
    }

    private String relationLabel(String rel) {
        if (rel == null) return "关联";
        return switch (rel.toLowerCase()) {
            case "contains" -> "包含";
            case "defines" -> "定义";
            case "depends_on" -> "依赖";
            case "maps_to" -> "映射";
            default -> "关联";
        };
    }

    private record GraphRecallResult(List<Map<String, Object>> rows, List<String> paths) {}

    /**
     * 提取中文滑动窗口 2-gram 与英文/数字词项（过滤常见虚词，最多 14 个），确保连续中文问句在无向量降级模式下高召回。
     */
    private List<String> extractTerms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        Set<String> stopBigrams = Set.of(
                "什么", "怎么", "多少", "可以", "请问", "一下", "我们", "你们", "他们", "是否", "需要", "应该", "哪些", "如何", "哪里", "为什么");
        Matcher matcher = TERM_PATTERN.matcher(query);
        while (matcher.find() && terms.size() < 14) {
            String token = matcher.group();
            if (token.matches("[\\u4e00-\\u9fa5]+")) {
                if (token.length() <= 3) {
                    if (!stopBigrams.contains(token)) {
                        terms.add(token);
                    }
                } else {
                    String cleaned = token.replaceAll("[的地得了吗呢吧啊呀请问怎么什么多少可以需要最多每天]", " ");
                    for (String seg : cleaned.split("\\s+")) {
                        if (seg.length() < 2) {
                            continue;
                        }
                        if (seg.length() <= 3 && !stopBigrams.contains(seg)) {
                            terms.add(seg);
                        } else {
                            for (int i = 0; i <= seg.length() - 2 && terms.size() < 14; i++) {
                                String bg = seg.substring(i, i + 2);
                                if (!stopBigrams.contains(bg)) {
                                    terms.add(bg);
                                }
                            }
                        }
                    }
                }
            } else {
                terms.add(token);
            }
        }
        return new ArrayList<>(terms);
    }

    private static Long toLong(Object v) {
        if (v instanceof Number n) {
            return n.longValue();
        }
        return v == null ? 0L : Long.parseLong(String.valueOf(v));
    }

    private static double toDouble(Object v) {
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return 0.0;
    }

    private static String toStr(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static class CandidateHit {
        Long id;
        Long kbId;
        String kbName;
        Long documentId;
        String fileName;
        Integer chunkIndex;
        String chunkType;
        String sectionTitle;
        Integer pageNumber;
        String question;
        String content;
        double vectorScore;
        double keywordScore;
        double graphScore;
        int vectorRank;
        int keywordRank;
        int graphRank;
        double rrfScore;
        Double rerankScore;

        static CandidateHit fromRow(Map<String, Object> row) {
            CandidateHit h = new CandidateHit();
            h.id = toLong(row.get("id"));
            h.kbId = toLong(row.get("kbId"));
            h.kbName = toStr(row.get("kbName"));
            h.documentId = toLong(row.get("documentId"));
            h.fileName = toStr(row.get("fileName"));
            h.chunkIndex = row.get("chunkIndex") instanceof Number n ? n.intValue() : 0;
            h.chunkType = toStr(row.get("chunkType"));
            h.sectionTitle = toStr(row.get("sectionTitle"));
            h.pageNumber = row.get("pageNumber") instanceof Number n ? n.intValue() : null;
            h.question = toStr(row.get("question"));
            h.content = toStr(row.get("content"));
            return h;
        }

        Map<String, Object> toMap(int rank) {
            double finalScore = rerankScore != null ? rerankScore : rrfScore;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", rank);
            m.put("chunkId", String.valueOf(id));
            m.put("kbId", String.valueOf(kbId));
            m.put("kbName", kbName);
            m.put("documentId", String.valueOf(documentId));
            m.put("fileName", fileName);
            m.put("chunkIndex", chunkIndex);
            m.put("chunkType", chunkType);
            m.put("sectionTitle", sectionTitle);
            m.put("pageNumber", pageNumber);
            m.put("question", question);
            m.put("content", content);
            m.put("vectorScore", round4(vectorScore));
            m.put("keywordScore", round4(keywordScore));
            m.put("graphScore", round4(graphScore));
            m.put("rrfScore", round4(rrfScore));
            m.put("rerankScore", rerankScore != null ? round4(rerankScore) : null);
            m.put("finalScore", round4(finalScore));
            return m;
        }

        private double round4(double v) {
            return Math.round(v * 10000.0) / 10000.0;
        }
    }
}
