package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.OffsetDateTime;

/**
 * 知识库文档主表实体（knowledge.kb_document）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.kb_document", autoResultMap = true)
public class KbDocumentEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String docNo;
    private String organizationId;
    private Long kbId;
    private String fileName;
    private String fileExt;
    private Long fileSize;
    private String fileSha256;
    private String storagePath;
    private String processMode;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private String chunkSeparator;
    private String status;
    private String errorMessage;
    private Integer chunkCount;
    private Integer vectorCount;
    private String createUserId;
    private String createUserName;
    private OffsetDateTime createTime;
    private String updateUserId;
    private String updateUserName;
    private OffsetDateTime updateTime;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean deletedFlag;
}
