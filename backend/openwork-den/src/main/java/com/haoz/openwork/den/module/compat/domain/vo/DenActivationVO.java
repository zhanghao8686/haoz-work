package com.haoz.openwork.den.module.compat.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 客户端账号激活状态返回对象（GET /v1/me/activation）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenActivationVO {

    /**
     * 当前员工账号是否已激活可用
     */
    private Boolean activated;

    /**
     * 当前员工 ID
     */
    private String userId;

    /**
     * 当前所在组织 ID
     */
    private String organizationId;

    /**
     * 是否已启用企业连接模式
     */
    private Boolean connectEnabled;
}
