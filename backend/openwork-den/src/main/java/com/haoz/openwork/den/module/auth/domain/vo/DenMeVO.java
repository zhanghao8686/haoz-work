package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 当前登录员工信息查询返回对象（GET /v1/me）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMeVO {

    /**
     * 当前登录员工的基本信息
     */
    private DenUserVO user;

    /**
     * 当前正在使用的组织 ID
     */
    private String activeOrgId;
}
