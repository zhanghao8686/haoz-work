package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.OffsetDateTime;

/**
 * 企业知识库主表实体（knowledge.kb_base）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.kb_base", autoResultMap = true)
public class KbBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String kbNo;
    private String organizationId;
    private String name;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;
    private String visibility;
    /** 知识库内容或访问规则修订号。 */
    private Long revision;
    private Integer chunkSize;
    private Integer chunkOverlap;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String chunkSeparator;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String embeddingProviderId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String embeddingModel;
    private Integer embeddingDim;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rerankProviderId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rerankModel;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String qaModelAlias;
    private String graphStatus;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean mcpEnabled;

    private String status;
    private String createUserId;
    private String createUserName;
    private OffsetDateTime createTime;
    private String updateUserId;
    private String updateUserName;
    private OffsetDateTime updateTime;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean deletedFlag;
}
