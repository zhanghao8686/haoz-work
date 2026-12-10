package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 桌面端使用一次性授权码换取登录态后的返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenHandoffExchangeVO {

    /**
     * 当前登录员工的基本信息
     */
    private DenUserVO user;

    /**
     * 桌面端正式使用的长期登录令牌（ow_ses_ 开头）
     */
    private String token;

    /**
     * 当前生效的组织详情
     */
    private DenOrgSummaryVO organization;

    /**
     * 是否启用企业连接模式（true 表示启用）
     */
    private Boolean connectEnabled;
}
