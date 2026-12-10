package com.haoz.openwork.den.module.auth.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

/**
 * 企业组织概要信息返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DenOrgSummaryVO {

    /**
     * 组织唯一 ID（org_ 开头）
     */
    private String id;

    /**
     * 组织短标识（英文/数字，用于路由与 SSO 识别）
     */
    private String slug;

    /**
     * 组织展示名称
     */
    private String name;

    /**
     * 组织状态：active 正常 / suspended 已停用 / archived 已归档
     */
    private String status;

    /**
     * 当前员工在该组织内的角色：owner 拥有者 / admin 管理员 / member 普通成员
     */
    private String role;
}
