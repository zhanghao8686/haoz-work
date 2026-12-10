package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 员工基础信息返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenUserVO {

    /**
     * 员工唯一 ID（usr_ 开头）
     */
    private String id;

    /**
     * 员工登录邮箱
     */
    private String email;

    /**
     * 员工姓名（兼容客户端 name 字段）
     */
    private String name;

    /**
     * 员工展示名称（与 name 一致）
     */
    private String displayName;
}
