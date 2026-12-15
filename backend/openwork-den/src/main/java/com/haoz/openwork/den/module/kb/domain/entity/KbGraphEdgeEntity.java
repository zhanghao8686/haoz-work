package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * 4 层语义图谱关系边实体（knowledge.kb_graph_edge）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.kb_graph_edge", autoResultMap = true)
public class KbGraphEdgeEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;

    private Long kbId;

    private Long sourceNodeId;

    private Long targetNodeId;

    /**
     * 关系类型（contains / defines / depends_on / relates_to / maps_to）
     */
    private String relationType;

    private String evidence;

    private BigDecimal weight;

    private String createUserId;

    private OffsetDateTime createTime;

    private String updateUserId;

    private OffsetDateTime updateTime;
}
