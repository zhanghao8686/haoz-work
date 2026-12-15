package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 4 层语义图谱节点实体（knowledge.kb_graph_node）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.kb_graph_node", autoResultMap = true)
public class KbGraphNodeEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;

    private Long kbId;

    /**
     * 层级（1 业务域 / 2 文档条款 / 3 业务实体与指标 / 4 物理表字段）
     */
    private Integer layer;

    /**
     * 节点类型（domain / document / metric_entity / table_column）
     */
    private String nodeType;

    private String name;

    private String normalizedKey;

    private String description;

    private String refId;

    private String createUserId;

    private OffsetDateTime createTime;

    private String updateUserId;

    private OffsetDateTime updateTime;
}
