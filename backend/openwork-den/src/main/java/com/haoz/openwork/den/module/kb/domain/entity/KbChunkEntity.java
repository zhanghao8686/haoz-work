package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.OffsetDateTime;

/**
 * 知识库分块与向量索引实体（knowledge.kb_chunk）。
 * embedding 向量列通过显式 CAST(... AS vector) SQL 读写，不走默认 JDBC 字段映射。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.kb_chunk", autoResultMap = true)
public class KbChunkEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;
    private Long kbId;
    private Long documentId;
    private Integer chunkIndex;
    private String chunkType;
    private String sectionTitle;
    private Integer pageNumber;
    private String question;
    private String content;
    private String searchText;
    private Integer charCount;

    @TableField(exist = false)
    private String embeddingLiteral;

    private Integer embeddingDim;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean enabled;

    private String createUserId;
    private OffsetDateTime createTime;
    private String updateUserId;
    private OffsetDateTime updateTime;
}
