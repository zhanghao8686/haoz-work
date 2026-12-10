package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 邮箱密码登录成功后的返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenLoginVO {

    /**
     * 后续请求放在 Authorization 请求头里的登录令牌（ow_ses_ 开头）
     */
    private String token;

    /**
     * 当前登录员工的基本信息
     */
    private DenUserVO user;

    /**
     * 登录后默认进入的组织 ID
     */
    private String activeOrgId;

    /**
     * 登录后默认进入的组织详情
     */
    private DenOrgSummaryVO organization;
}
