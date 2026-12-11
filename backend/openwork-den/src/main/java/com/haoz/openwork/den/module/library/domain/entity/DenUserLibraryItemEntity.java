package com.haoz.openwork.den.module.library.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 员工个人资料库云端同步实体（对应 den.den_user_library_item）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "den.den_user_library_item", autoResultMap = true)
public class DenUserLibraryItemEntity {

    /**
     * 资料库条目主键 ID（lib_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 所属员工用户 ID
     */
    private String userId;

    /**
     * 条目类型（prompt / skill / snippet / config）
     */
    private String itemType;

    /**
     * 条目名称
     */
    private String name;

    /**
     * 条目内容 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String contentJson;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
