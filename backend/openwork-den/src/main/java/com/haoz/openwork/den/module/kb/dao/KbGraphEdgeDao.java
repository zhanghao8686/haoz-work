package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphEdgeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

/**
 * 4 层语义图谱关系边 DAO（ON CONFLICT 写入与 WITH RECURSIVE 递归 CTE 遍历定义在 KbGraphEdgeMapper.xml）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbGraphEdgeDao extends BaseMapper<KbGraphEdgeEntity> {

    /**
     * 幂等写入图谱关系边并返回边 ID。
     */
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
     * PostgreSQL WITH RECURSIVE 递归 CTE 双向多跳遍历（1~4 跳，带路径防环）。
     */
    List<Long> findSubgraphNodeIdsRecursive(
            @Param("kbId") Long kbId,
            @Param("seedIds") List<Long> seedIds,
            @Param("maxHops") int maxHops);
}
