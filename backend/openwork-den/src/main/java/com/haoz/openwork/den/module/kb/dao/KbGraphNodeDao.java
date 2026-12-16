package com.haoz.openwork.den.module.kb.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haoz.openwork.den.module.kb.domain.entity.KbGraphNodeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 4 层语义图谱节点 DAO（常规查询走 BaseMapper/Lambda，ON CONFLICT 幂等写入定义在 KbGraphNodeMapper.xml）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Mapper
public interface KbGraphNodeDao extends BaseMapper<KbGraphNodeEntity> {

    /**
     * 幂等插入或更新图谱节点（按 kb_id + layer + normalized_key 归一化去重并返回节点 ID）。
     */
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
}
