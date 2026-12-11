package com.haoz.openwork.den.module.sso.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 企业单点登录（OIDC/SAML）提供商配置实体（对应 den.den_sso_provider）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "den.den_sso_provider", autoResultMap = true)
public class DenSsoProviderEntity {

    /**
     * SSO 提供商主键 ID（sso_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 协议类型（oidc / saml）
     */
    private String protocol;

    /**
     * 绑定的企业邮箱域名（如 company.com，全局唯一）
     */
    private String emailDomain;

    /**
     * OIDC Issuer 地址（如 https://open.feishu.cn/open-apis/authen/v1）
     */
    private String issuerUrl;

    /**
     * OAuth/OIDC Client ID
     */
    private String clientId;

    /**
     * Client Secret 密文（AES-256-GCM）
     */
    private String clientSecretEnc;

    /**
     * 扩展配置 JSON（如自定义 authorizationEndpoint / tokenEndpoint / scope）
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String extraConfigJson;

    /**
     * 是否强制该域名走 SSO 登录（禁止密码登录）
     */
    private Boolean enforcedFlag;

    /**
     * 是否启用
     */
    private Boolean enabledFlag;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
