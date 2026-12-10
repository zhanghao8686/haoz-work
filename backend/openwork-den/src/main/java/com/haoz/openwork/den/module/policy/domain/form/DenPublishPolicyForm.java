package com.haoz.openwork.den.module.policy.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 管理员发布新版本桌面安全策略的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenPublishPolicyForm {

    /**
     * 是否强制员工只能在沙箱模式下运行（true=强制沙箱，false=不限制）
     */
    private Boolean sandboxOnly = Boolean.FALSE;

    /**
     * 是否允许员工在客户端自己填写个人大模型 Key（false=只能用公司网关模型）
     */
    private Boolean allowLocalProviderKeys = Boolean.FALSE;

    /**
     * 其他扩展桌面策略配置（如品牌名称 brandAppName、文件上传/外发规则等）
     */
    private Map<String, Object> policy;
}
