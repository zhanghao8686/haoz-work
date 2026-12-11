package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 通用操作成功返回对象（用于退出登录、发送邮箱验证码等兼容接口）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenSimpleOkVO {

    /**
     * 操作是否成功
     */
    private boolean ok;

    /**
     * 兼容客户端 success 字段
     */
    private boolean success;

    /**
     * 提示信息
     */
    private String message;
}
