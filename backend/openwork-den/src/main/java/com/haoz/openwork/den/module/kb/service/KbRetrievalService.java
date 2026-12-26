package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.kb.dao.KbBaseDao;
import com.haoz.openwork.den.module.kb.dao.KbChunkDao;
import com.haoz.openwork.den.module.kb.dao.KbDocumentDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbBaseEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbChunkEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbDocumentEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;
import com.haoz.openwork.den.module.kb.parser.KbParsedChunk;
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
    private final DenOrganizationFacade organizations;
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
        if (requestedKbIds == null) throw DenApiException.badRequest("invalid_scope", "请明确选择检索范围");
        return search(organizationId, userId, query, new KbScope("kbs", requestedKbIds, List.of()), topK, mcpOnly, null);
    }

    /** 将“全部”冻结为本次有权集合；指定文件要求库和文件逐个对应，同名不参与判定。 */
    public KbScope resolveScope(String org, String user, KbScope requested, boolean mcp) {
        if ("none".equals(requested.mode())) throw DenApiException.badRequest("invalid_scope", "未选择资料，不能检索");
        List<Long> allowed = kbBaseService.resolveAuthorizedKbIds(org, user, null,
                "allAuthorized".equals(requested.mode()) ? null : requested.kbIds(), mcp);
        if (allowed.isEmpty()) throw DenApiException.notFound("资料不存在或无权访问");
        if (requested.documentIds().isEmpty()) return new KbScope("kbs", allowed.stream().sorted().toList(), List.of());
        var docs = documentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>()
                .eq(KbDocumentEntity::getOrganizationId, org).in(KbDocumentEntity::getKbId, allowed)
                .in(KbDocumentEntity::getId, requested.documentIds()).eq(KbDocumentEntity::getStatus, "ready")
                .apply("deleted_flag = FALSE"));
        if (docs.size() != requested.documentIds().size() || docs.stream().map(KbDocumentEntity::getKbId).distinct().count() != allowed.size()
                || docs.stream().anyMatch(d -> !storage.available(d))) {
            throw DenApiException.notFound("资料不存在或无权访问");
        }
        return requested;
    }

    /** 搜索与受管问答共享授权校验，轮次的截止时间和取消信号贯穿所有外发尝试。 */
    public Map<String, Object> search(String org, String user, String query, KbScope requested, int topK,
                                      boolean mcp, KbEmbeddingClient.Context turn) {
        if (!StringUtils.hasText(query) || query.length() > 6000) throw DenApiException.badRequest("invalid_query", "请输入有效检索内容");
        var scope = resolveScope(org, user, requested, mcp);
        var context = turn == null ? KbEmbeddingClient.Context.search(org, user, scope.kbIds()) : turn;
        if (!org.equals(context.org()) || !user.equals(context.user()) || !context.kbIds().containsAll(scope.kbIds())) {
            throw DenApiException.forbidden("检索身份或范围不符");
        }
        Runnable guard = () -> {
            context.recheck().run();
            resolveScope(org, user, scope, mcp);
        };
        var checked = new KbEmbeddingClient.Context(org, user, scope.kbIds(), context.turnId(), context.deadline(), guard);
        var result = executeRetrieval(org, scope.kbIds(), scope.documentIds().isEmpty() ? null : scope.documentIds(),
                query, topK, "hybrid", checked);
        guard.run();
        return result;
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
        if (kbIds == null || kbIds.isEmpty()) throw DenApiException.badRequest("invalid_scope", "请选择测试库");
        var targetIds = kbIds.stream().distinct().sorted().toList();
        String safeMode = StringUtils.hasText(mode) ? mode.trim().toLowerCase() : "hybrid";
        return executeRetrieval(organizationId, targetIds, null, query, topK, safeMode,
                operator != null && operator.matches("admin:[0-9]+")
                        ? KbEmbeddingClient.Context.search(organizationId, operator, targetIds) : null);
    }

    private Map<String, Object> executeRetrieval(
            String organizationId, List<Long> authorizedKbIds, List<Long> files, String query, int topK, String mode,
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
                new LambdaQueryWrapper<KbBaseEntity>().in(KbBaseEntity::getId, authorizedKbIds)
                        .eq(KbBaseEntity::getOrganizationId, organizationId).eq(KbBaseEntity::getStatus, "active")
                        .apply("deleted_flag = FALSE").orderByAsc(KbBaseEntity::getId));
        if (targetKbs.size() != authorizedKbIds.size()) throw DenApiException.notFound("资料不存在或无权访问");

        // 不同库可能有不同上游审批，即使向量维度一致也分别校验。
        List<Map<String, Object>> vectorRows = new ArrayList<>();
        boolean usedVector = false;
        if (!"keyword".equals(mode) && context != null) {
            for (KbBaseEntity kb : targetKbs) {
                if (kb.getEmbeddingDim() == null || !StringUtils.hasText(kb.getEmbeddingModel())) continue;
                var qVec = embeddingClient.embed(forLibrary(context, kb), kb.getEmbeddingProviderId(), kb.getEmbeddingModel(), cleanedQuery);
                if (qVec.isPresent() && qVec.get().length == kb.getEmbeddingDim()) {
                    usedVector = true;
                    vectorRows.addAll(vectorStore.searchByVector(organizationId, List.of(kb.getId()), files, qVec.get(), recallLimit));
                }
            }
            vectorRows.sort(Comparator.comparingDouble((Map<String, Object> m) -> toDouble(m.get("vectorScore"))).reversed());
        }

        // 2. 中文关键词检索路（pg_trgm + 多词项匹配，无向量时独立兜底）
        List<String> terms = extractTerms(cleanedQuery);
        List<Map<String, Object>> keywordRows = List.of();
        if (!"vector".equals(mode) || !usedVector) {
            keywordRows = vectorStore.searchByKeyword(organizationId, authorizedKbIds, files, cleanedQuery, terms, recallLimit);
        }

        // 2.5 GraphRAG 第 3 路：仅对已构建图谱（graph_status = 'ready'）的授权库自动触发 2 跳子图扩展
        boolean graphAllowed = files == null && organizations.managedWork(organizationId) == DenOrganizationFacade.ManagedWork.LEGACY;
        GraphRecallResult graphRecall = graphAllowed ? recallByGraphSubgraph(organizationId, targetKbs, cleanedQuery, terms)
                : new GraphRecallResult(List.of(), List.of());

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

        var verified = new LinkedHashMap<Long, KbDocumentEntity>();
        if (!merged.isEmpty()) {
            var ids = merged.values().stream().map(hit -> hit.documentId).distinct().toList();
            documentDao.selectList(new LambdaQueryWrapper<KbDocumentEntity>().in(KbDocumentEntity::getId, ids)
                    .eq(KbDocumentEntity::getOrganizationId, organizationId).in(KbDocumentEntity::getKbId, authorizedKbIds)
                    .eq(KbDocumentEntity::getStatus, "ready").apply("deleted_flag = FALSE"))
                    .stream().filter(storage::available).forEach(d -> verified.put(d.getId(), d));
        }
        merged.values().removeIf(hit -> !verified.containsKey(hit.documentId)
                || !verified.get(hit.documentId).getKbId().equals(hit.kbId));
        List<CandidateHit> ranked = new ArrayList<>(merged.values());
        ranked.sort(Comparator.comparingDouble((CandidateHit h) -> h.rrfScore).reversed()
                .thenComparing(Comparator.comparingDouble((CandidateHit h) -> h.vectorScore + h.keywordScore).reversed())
                .thenComparing(h -> h.id));

        List<CandidateHit> topCandidates = ranked.size() > recallLimit ? ranked.subList(0, recallLimit) : ranked;

        // 模型打分不跨策略比较，只替换本库在融合排序中占用的位置。
        boolean usedRerank = false;
        if (context != null && "hybrid".equals(mode)) {
            for (var kb : targetKbs) {
                if (!StringUtils.hasText(kb.getRerankModel())) continue;
                var group = new ArrayList<>(topCandidates.stream().filter(h -> kb.getId().equals(h.kbId)).toList());
                if (group.isEmpty()) continue;
                var scores = embeddingClient.rerank(forLibrary(context, kb), kb.getRerankProviderId(),
                        kb.getRerankModel(), cleanedQuery, group.stream().map(h -> h.content).toList());
                if (scores.isEmpty()) continue;
                scores.get().forEach((i, score) -> group.get(i).rerankScore = score);
                group.sort(Comparator.comparing(h -> h.rerankScore, Comparator.nullsLast(Comparator.reverseOrder())));
                int next = 0;
                for (int i = 0; i < topCandidates.size(); i++) {
                    if (kb.getId().equals(topCandidates.get(i).kbId)) topCandidates.set(i, group.get(next++));
                }
                usedRerank = true;
            }
        }

        List<Map<String, Object>> hits = new ArrayList<>();
        int limit = Math.min(safeTopK, topCandidates.size());
        // 每份命中的原件只解析一次，不把整批大文档留在内存中。
        var selected = topCandidates.subList(0, limit);
        for (var id : selected.stream().map(hit -> hit.documentId).distinct().toList()) {
            var blocks = storage.source(verified.get(id));
            for (var hit : selected) {
                if (!id.equals(hit.documentId)) continue;
                var block = KbParsedChunk.match(blocks, hit.chunkIndex, hit.content, hit.pageNumber);
                if (block != null) hit.locator = block.getLocator();
            }
        }
        for (int i = 0; i < limit; i++) {
            var candidate = topCandidates.get(i);
            var row = candidate.toMap(i + 1);
            row.put("sourceVersion", verified.get(candidate.documentId).getDocNo());
            hits.add(row);
        }

        boolean graphEnhanced = !graphRecall.rows().isEmpty() || !graphRecall.paths().isEmpty();
        String actualMode = usedVector
                ? ("vector".equals(mode) ? "vector" : usedRerank ? "hybrid_rerank" : graphEnhanced ? "hybrid_graph" : "hybrid")
                : (usedRerank ? "keyword_rerank" : graphEnhanced ? "keyword_graph" : "keyword_only");
        response.put("retrievalMode", actualMode);
        response.put("graphEnhanced", graphEnhanced);
        response.put("graphPaths", graphRecall.paths());
        response.put("hits", hits);
        return response;
    }

    /** 以库为最小策略组，保留整轮重验与截止时间。 */
    private KbEmbeddingClient.Context forLibrary(KbEmbeddingClient.Context context, KbBaseEntity kb) {
        return new KbEmbeddingClient.Context(context.org(), context.user(), List.of(kb.getId()), context.turnId(),
                context.deadline(), context.recheck());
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
            if (nodeMap.isEmpty() || nodeMap.values().stream().anyMatch(n -> !organizationId.equals(n.getOrganizationId())
                    || !kb.getId().equals(n.getKbId())) || edgeMap.values().stream().anyMatch(e ->
                    !organizationId.equals(e.getOrganizationId()) || !kb.getId().equals(e.getKbId()))) {
                continue;
            }
            Set<String> pendingPaths = new LinkedHashSet<>();
            // 组装人类可读的跨文档/实体关联路径（最多 5 条）
            for (KbGraphEdgeEntity edge : edgeMap.values()) {
                if (pathSet.size() + pendingPaths.size() >= 5) {
                    break;
                }
                KbGraphNodeEntity src = nodeMap.get(edge.getSourceNodeId());
                KbGraphNodeEntity tgt = nodeMap.get(edge.getTargetNodeId());
                if (src != null && tgt != null) {
                    pendingPaths.add(src.getName() + " → " + relationLabel(edge.getRelationType()) + " → " + tgt.getName());
                }
            }
            // 收集 2 跳子图触达的 L2 文档 ID，拉取对应已启用分块参与三路 RRF 融合
            Set<Long> docIds = new LinkedHashSet<>();
            for (KbGraphNodeEntity node : nodeMap.values()) {
                if (Integer.valueOf(2).equals(node.getLayer())) {
                    try {
                        docIds.add(Long.parseLong(node.getRefId()));
                    } catch (NumberFormatException ignored) {
                        docIds.clear();
                        break;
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
                    .eq(KbDocumentEntity::getOrganizationId, organizationId)
                    .eq(KbDocumentEntity::getStatus, "ready")
                    .apply("deleted_flag = FALSE"))) {
                if (storage.available(doc)) docMap.put(doc.getId(), doc);
            }
            if (docMap.size() != docIds.size()) {
                continue;
            }
            List<KbChunkEntity> chunks = chunkDao.selectList(new LambdaQueryWrapper<KbChunkEntity>()
                    .eq(KbChunkEntity::getOrganizationId, organizationId)
                    .eq(KbChunkEntity::getKbId, kb.getId())
                    .in(KbChunkEntity::getDocumentId, docMap.keySet())
                    .apply("enabled = TRUE")
                    .orderByAsc(KbChunkEntity::getChunkIndex)
                    .last("LIMIT 10"));
            if (chunks.stream().map(KbChunkEntity::getDocumentId).distinct().count() != docIds.size()) continue;
            pathSet.addAll(pendingPaths);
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
        String locator;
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
            m.put("locator", locator);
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
