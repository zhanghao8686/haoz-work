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
 * 企业只读业务数据源主实体（knowledge.bi_datasource）。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Data
@TableName(value = "knowledge.bi_datasource", autoResultMap = true)
public class BiDatasourceEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String dsNo;

    private String organizationId;

    private String name;

    /**
     * postgresql / mysql
     */
    private String dbType;

    private String jdbcUrl;

    private String username;

    private String passwordEnc;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String schemaSnapshotJson;

    /**
     * 允许智能问数的白名单表名数组（JSONB；空数组表示暂未限制）
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String allowedTablesJson;

    /**
     * PII 敏感脱敏列配置数组（JSONB；支持全局列名或 table.column 格式）
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String sensitiveColumnsJson;

    private String status;

    private OffsetDateTime lastSyncedAt;

    private String createUserId;

    private String createUserName;

    private OffsetDateTime createTime;

    private String updateUserId;

    private String updateUserName;

    private OffsetDateTime updateTime;

    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean deletedFlag;
}
