package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

/**
 * 4 层语义图谱关系边 DAO（含 PostgreSQL WITH RECURSIVE 3~4 跳无环子图遍历）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbGraphEdgeDao extends BaseMapper<KbGraphEdgeEntity> {

    /**
     * 幂等写入图谱关系边并返回边 ID。
     */
    @Select("""
            INSERT INTO knowledge.kb_graph_edge (
                organization_id, kb_id, source_node_id, target_node_id, relation_type, evidence, weight,
                create_user_id, update_user_id
            ) VALUES (
                #{organizationId}, #{kbId}, #{sourceNodeId}, #{targetNodeId}, #{relationType}, #{evidence}, #{weight},
                #{actorId}, #{actorId}
            )
            ON CONFLICT (kb_id, source_node_id, target_node_id, relation_type) DO UPDATE SET
                evidence = COALESCE(EXCLUDED.evidence, knowledge.kb_graph_edge.evidence),
                weight = GREATEST(knowledge.kb_graph_edge.weight, EXCLUDED.weight),
                update_user_id = EXCLUDED.update_user_id,
                update_time = CURRENT_TIMESTAMP
            RETURNING id
            """)
    Long upsertEdge(
            @Param("organizationId") String organizationId,
            @Param("kbId") Long kbId,
            @Param("sourceNodeId") Long sourceNodeId,
            @Param("targetNodeId") Long targetNodeId,
            @Param("relationType") String relationType,
            @Param("evidence") String evidence,
            @Param("weight") BigDecimal weight,
            @Param("actorId") String actorId);

    /**
     * PostgreSQL 递归 CTE 双向多跳遍历（支持 1~4 跳，使用路径数组防环），返回命中的全部节点 ID。
     */
    @Select("""
            <script>
            WITH RECURSIVE graph_walk (node_id, depth, path) AS (
                SELECT n.id, 0, ARRAY[n.id]
                FROM knowledge.kb_graph_node n
                WHERE n.kb_id = #{kbId}
                  AND n.id IN
                  <foreach collection="seedIds" item="sid" open="(" separator="," close=")">
                      #{sid}
                  </foreach>
                UNION ALL
                SELECT CASE WHEN e.source_node_id = gw.node_id THEN e.target_node_id ELSE e.source_node_id END AS next_id,
                       gw.depth + 1,
                       gw.path || (CASE WHEN e.source_node_id = gw.node_id THEN e.target_node_id ELSE e.source_node_id END)
                FROM graph_walk gw
                INNER JOIN knowledge.kb_graph_edge e
                    ON e.kb_id = #{kbId}
                   AND (e.source_node_id = gw.node_id OR e.target_node_id = gw.node_id)
                WHERE gw.depth &lt; #{maxHops}
                  AND NOT ((CASE WHEN e.source_node_id = gw.node_id THEN e.target_node_id ELSE e.source_node_id END) = ANY(gw.path))
            )
            SELECT DISTINCT node_id FROM graph_walk
            </script>
            """)
    List<Long> findSubgraphNodeIdsRecursive(
            @Param("kbId") Long kbId,
            @Param("seedIds") List<Long> seedIds,
            @Param("maxHops") int maxHops);
}
