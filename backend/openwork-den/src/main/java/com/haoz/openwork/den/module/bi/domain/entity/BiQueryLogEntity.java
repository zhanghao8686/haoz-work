package com.haoz.openwork.den.module.bi.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haoz.openwork.den.config.PgJsonbTypeHandler;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 智能问数 SQL 执行与图表审计实体（knowledge.bi_query_log）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.bi_query_log", autoResultMap = true)
public class BiQueryLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;

    private Long datasourceId;

    private String question;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String matchedMetricsJson;

    private String generatedSql;

    private String chartType;

    private Integer rowCount;

    private Integer durationMs;

    /**
     * success / blocked / failed
     */
    private String status;

    private String errorMessage;

    private String createUserId;

    private OffsetDateTime createTime;

    private String updateUserId;

    private OffsetDateTime updateTime;
}
