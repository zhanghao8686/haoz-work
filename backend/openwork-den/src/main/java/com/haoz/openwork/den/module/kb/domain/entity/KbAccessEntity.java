package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 知识库访问授权规则实体（knowledge.kb_access）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName("knowledge.kb_access")
public class KbAccessEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;
    private Long kbId;
    private String subjectType;
    private String subjectId;
    private String createUserId;
    private OffsetDateTime createTime;
    private String updateUserId;
    private OffsetDateTime updateTime;
}
