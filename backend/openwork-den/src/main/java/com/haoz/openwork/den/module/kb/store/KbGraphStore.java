package com.haoz.openwork.den.module.kb.store;

import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;

import java.math.BigDecimal;
import java.util.List;

/**
 * 4 层语义图谱存储抽象接口（默认 PostgreSQL 递归 CTE 实现，后续可零侵入替换为 Neo4j / Apache AGE）。
 *
 * @author haoz
 * @date 2026-12-15
 */
public interface KbGraphStore {

    Long upsertNode(
            String organizationId,
            Long kbId,
            int layer,
            String nodeType,
            String name,
            String description,
            String refId,
            String actorId);

    Long upsertEdge(
            String organizationId,
            Long kbId,
            Long sourceNodeId,
            Long targetNodeId,
            String relationType,
            String evidence,
            BigDecimal weight,
            String actorId);

    void deleteNode(Long kbId, Long nodeId);

    void deleteEdge(Long kbId, Long edgeId);

    void cleanupDocumentNodes(Long kbId, Long docId);

    GraphData getFullGraph(Long kbId);

    GraphData querySubgraphByKeyword(Long kbId, String keyword, int maxHops);

    record GraphData(List<KbGraphNodeEntity> nodes, List<KbGraphEdgeEntity> edges, List<Long> seedNodeIds) {}
}
