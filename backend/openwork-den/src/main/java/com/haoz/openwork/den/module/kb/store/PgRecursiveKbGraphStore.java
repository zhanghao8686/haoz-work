package com.haoz.openwork.den.module.kb.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.den.module.kb.dao.KbGraphEdgeDao;
import com.haoz.openwork.den.module.kb.dao.KbGraphNodeDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * 基于 PostgreSQL WITH RECURSIVE 递归 CTE 的 4 层语义图谱存储实现（3~4 跳毫秒级无环查询）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Component
@RequiredArgsConstructor
public class PgRecursiveKbGraphStore implements KbGraphStore {

    private final KbGraphNodeDao nodeDao;
    private final KbGraphEdgeDao edgeDao;

    @Override
    public Long upsertNode(
            String organizationId,
            Long kbId,
            int layer,
            String nodeType,
            String name,
            String description,
            String refId,
            String actorId) {
        String cleanName = name == null ? "未命名节点" : name.trim();
        if (cleanName.length() > 160) {
            cleanName = cleanName.substring(0, 160);
        }
        String normKey = normalizeKey(cleanName);
        String cleanDesc = description != null && description.length() > 500
                ? description.substring(0, 500)
                : description;
        return nodeDao.upsertNode(organizationId, kbId, layer, nodeType, cleanName, normKey, cleanDesc, refId, actorId);
    }

    @Override
    public Long upsertEdge(
            String organizationId,
            Long kbId,
            Long sourceNodeId,
            Long targetNodeId,
            String relationType,
            String evidence,
            BigDecimal weight,
            String actorId) {
        if (sourceNodeId == null || targetNodeId == null || sourceNodeId.equals(targetNodeId)) {
            return null;
        }
        String cleanEvidence = evidence != null && evidence.length() > 300 ? evidence.substring(0, 300) : evidence;
        BigDecimal safeWeight = weight != null ? weight : new BigDecimal("1.00");
        return edgeDao.upsertEdge(organizationId, kbId, sourceNodeId, targetNodeId, relationType, cleanEvidence, safeWeight, actorId);
    }

    @Override
    public void deleteNode(Long kbId, Long nodeId) {
        edgeDao.delete(new LambdaQueryWrapper<KbGraphEdgeEntity>()
                .eq(KbGraphEdgeEntity::getKbId, kbId)
                .and(w -> w.eq(KbGraphEdgeEntity::getSourceNodeId, nodeId)
                        .or()
                        .eq(KbGraphEdgeEntity::getTargetNodeId, nodeId)));
        nodeDao.delete(new LambdaQueryWrapper<KbGraphNodeEntity>()
                .eq(KbGraphNodeEntity::getKbId, kbId)
                .eq(KbGraphNodeEntity::getId, nodeId));
    }

    @Override
    public void deleteEdge(Long kbId, Long edgeId) {
        edgeDao.delete(new LambdaQueryWrapper<KbGraphEdgeEntity>()
                .eq(KbGraphEdgeEntity::getKbId, kbId)
                .eq(KbGraphEdgeEntity::getId, edgeId));
    }

    @Override
    public void cleanupDocumentNodes(Long kbId, Long docId) {
        if (kbId == null || docId == null) {
            return;
        }
        List<KbGraphNodeEntity> docNodes = nodeDao.selectList(new LambdaQueryWrapper<KbGraphNodeEntity>()
                .eq(KbGraphNodeEntity::getKbId, kbId)
                .eq(KbGraphNodeEntity::getLayer, 2)
                .eq(KbGraphNodeEntity::getRefId, String.valueOf(docId)));
        for (KbGraphNodeEntity n : docNodes) {
            deleteNode(kbId, n.getId());
        }
    }

    @Override
    public GraphData getFullGraph(Long kbId) {
        List<KbGraphNodeEntity> nodes = nodeDao.selectList(new LambdaQueryWrapper<KbGraphNodeEntity>()
                .eq(KbGraphNodeEntity::getKbId, kbId)
                .orderByAsc(KbGraphNodeEntity::getLayer)
                .orderByAsc(KbGraphNodeEntity::getId));
        List<KbGraphEdgeEntity> edges = edgeDao.selectList(new LambdaQueryWrapper<KbGraphEdgeEntity>()
                .eq(KbGraphEdgeEntity::getKbId, kbId)
                .orderByAsc(KbGraphEdgeEntity::getId));
        return new GraphData(nodes, edges, List.of());
    }

    @Override
    public GraphData querySubgraphByKeyword(Long kbId, String keyword, int maxHops) {
        int safeHops = Math.max(1, Math.min(4, maxHops <= 0 ? 3 : maxHops));
        String kw = keyword.trim();
        List<Long> seedIds = nodeDao.selectList(new LambdaQueryWrapper<KbGraphNodeEntity>()
                        .select(KbGraphNodeEntity::getId)
                        .eq(KbGraphNodeEntity::getKbId, kbId)
                        .and(w -> w.apply("name ILIKE CONCAT('%', {0}, '%')", kw)
                                .or()
                                .apply("COALESCE(description, '') ILIKE CONCAT('%', {0}, '%')", kw))
                        .orderByAsc(KbGraphNodeEntity::getLayer)
                        .orderByAsc(KbGraphNodeEntity::getId)
                        .last("LIMIT 20"))
                .stream()
                .map(KbGraphNodeEntity::getId)
                .toList();
        if (seedIds.isEmpty()) {
            return new GraphData(List.of(), List.of(), List.of());
        }
        List<Long> subgraphNodeIds = edgeDao.findSubgraphNodeIdsRecursive(kbId, seedIds, safeHops);
        if (subgraphNodeIds.isEmpty()) {
            return new GraphData(List.of(), List.of(), seedIds);
        }
        List<KbGraphNodeEntity> nodes = nodeDao.selectList(new LambdaQueryWrapper<KbGraphNodeEntity>()
                .eq(KbGraphNodeEntity::getKbId, kbId)
                .in(KbGraphNodeEntity::getId, subgraphNodeIds)
                .orderByAsc(KbGraphNodeEntity::getLayer)
                .orderByAsc(KbGraphNodeEntity::getId));
        List<KbGraphEdgeEntity> edges = edgeDao.selectList(new LambdaQueryWrapper<KbGraphEdgeEntity>()
                .eq(KbGraphEdgeEntity::getKbId, kbId)
                .in(KbGraphEdgeEntity::getSourceNodeId, subgraphNodeIds)
                .in(KbGraphEdgeEntity::getTargetNodeId, subgraphNodeIds)
                .orderByAsc(KbGraphEdgeEntity::getId));
        return new GraphData(nodes, edges, seedIds);
    }

    public static String normalizeKey(String name) {
        if (name == null) {
            return "unknown";
        }
        String norm = name.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s_\\-./·•()（）\\[\\]【】]+", "");
        if (norm.isEmpty()) {
            norm = name.trim().toLowerCase(Locale.ROOT);
        }
        return norm.length() > 180 ? norm.substring(0, 180) : norm;
    }
}
