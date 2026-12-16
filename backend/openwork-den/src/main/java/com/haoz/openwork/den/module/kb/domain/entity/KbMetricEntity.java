package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haoz.openwork.den.config.PgJsonbTypeHandler;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.OffsetDateTime;

/**
 * 企业业务指标主实体（knowledge.kb_metric）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.kb_metric", autoResultMap = true)
public class KbMetricEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String metricNo;

    private String organizationId;

    private Long kbId;

    private String name;

    private String code;

    /**
     * 指标同义词与口语别名数组（JSONB，如 ["GMV", "有效营收"]）
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String aliasesJson;

    private String domainName;

    private String definition;

    private String formulaExpr;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String dimensionsJson;

    private Long datasourceId;

    private String tableName;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String columnMappingJson;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String sourceDocIdsJson;

    /**
     * draft 待审核 / approved 已生效 / archived 已归档
     */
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
