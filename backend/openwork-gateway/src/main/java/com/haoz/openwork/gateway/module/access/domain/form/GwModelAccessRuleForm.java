package com.haoz.openwork.gateway.module.access.domain.form;

import lombok.Data;

/**
 * 保存单条模型访问权限规则的请求参数。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class GwModelAccessRuleForm {

    /**
     * 主体类型：org_all（全组织）/ role（按角色）/ user（按成员）
     */
    private String subjectType;

    /**
     * 主体标识（org_all 可留空，role 填角色名如 admin/member，user 填用户 ID）
     */
    private String subjectId;

    /**
     * 是否允许调用（true=允许，false=拒绝）
     */
    private Boolean allowFlag = Boolean.TRUE;
}
