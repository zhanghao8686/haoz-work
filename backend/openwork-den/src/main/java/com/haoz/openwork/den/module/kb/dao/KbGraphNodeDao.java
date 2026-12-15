package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 4 层语义图谱节点 DAO。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbGraphNodeDao extends BaseMapper<KbGraphNodeEntity> {

    /**
     * 幂等插入或更新图谱节点（按 kb_id + layer + normalized_key 归一化去重并返回节点 ID）。
     */
    @Select("""
            INSERT INTO knowledge.kb_graph_node (
                organization_id, kb_id, layer, node_type, name, normalized_key, description, ref_id,
                create_user_id, update_user_id
            ) VALUES (
                #{organizationId}, #{kbId}, #{layer}, #{nodeType}, #{name}, #{normalizedKey}, #{description}, #{refId},
                #{actorId}, #{actorId}
            )
            ON CONFLICT (kb_id, layer, normalized_key) DO UPDATE SET
                name = EXCLUDED.name,
                description = COALESCE(EXCLUDED.description, knowledge.kb_graph_node.description),
                ref_id = COALESCE(EXCLUDED.ref_id, knowledge.kb_graph_node.ref_id),
                update_user_id = EXCLUDED.update_user_id,
                update_time = CURRENT_TIMESTAMP
            RETURNING id
            """)
    Long upsertNode(
            @Param("organizationId") String organizationId,
            @Param("kbId") Long kbId,
            @Param("layer") int layer,
            @Param("nodeType") String nodeType,
            @Param("name") String name,
            @Param("normalizedKey") String normalizedKey,
            @Param("description") String description,
            @Param("refId") String refId,
            @Param("actorId") String actorId);

    /**
     * 按关键词在指定知识库中匹配种子节点 ID。
     */
    @Select("""
            SELECT id
            FROM knowledge.kb_graph_node
            WHERE kb_id = #{kbId}
              AND (name ILIKE CONCAT('%', #{keyword}, '%') OR COALESCE(description, '') ILIKE CONCAT('%', #{keyword}, '%'))
            ORDER BY layer ASC, id ASC
            LIMIT 20
            """)
    List<Long> findSeedNodeIds(@Param("kbId") Long kbId, @Param("keyword") String keyword);
}
