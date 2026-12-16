package com.haoz.openwork.den.module.bi.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haoz.openwork.den.config.PgJsonbTypeHandler;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.OffsetDateTime;

/**
 * ChatBI 黄金 SQL 示例库实体（knowledge.bi_golden_sql）。
 *
 * @author haoz
 * @date 2026-12-16
 */
@Data
@TableName(value = "knowledge.bi_golden_sql", autoResultMap = true)
public class BiGoldenSqlEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;

    private Long datasourceId;

    private String question;

    private String sqlText;

    private String description;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String tagsJson;

    private Integer useCount;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean enabled;

    private String createUserId;

    private String createUserName;

    private OffsetDateTime createTime;

    private String updateUserId;

    private String updateUserName;

    private OffsetDateTime updateTime;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean deletedFlag;
}
