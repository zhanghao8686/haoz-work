package com.haoz.openwork.gateway.module.access.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.LocalDateTime;

/**
 * 模型细粒度可见与调用权限实体，对应 gateway.gw_model_access 表。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "gateway.gw_model_access", autoResultMap = true)
public class GwModelAccessEntity {

    /**
     * 权限主键 ID（gma_ 开头）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 关联的模型目录 ID（gw_model_catalog.id）
     */
    private String modelId;

    /**
     * 授权主体类型：org_all（全组织）/ role（角色）/ user（指定成员）
     */
    private String subjectType;

    /**
     * 授权主体标识（org_all 为空串，role 为角色名，user 为成员用户 ID）
     */
    private String subjectId;

    /**
     * 是否允许可见与调用（true=允许，false=拒绝）
     */
    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean allowFlag;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
