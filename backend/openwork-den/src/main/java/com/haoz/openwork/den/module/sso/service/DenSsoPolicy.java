package com.haoz.openwork.den.module.sso.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.sso.dao.DenSsoProviderDao;
import com.haoz.openwork.den.module.sso.domain.entity.DenSsoProviderEntity;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 企业域名发现与登录方式共用同一条策略，避免密码和验证码入口各自判断。
 *
 * @author haoz
 * @date 2026-12-29
 */
@Component
@RequiredArgsConstructor
public class DenSsoPolicy {
    private final DenSsoProviderDao providers;

    /** SAML 仅保留配置，不能作为可用的登录入口。 */
    public DenSsoProviderEntity findEnabled(String email) {
        String normalized = StringUtils.trimToEmpty(email).toLowerCase(Locale.ROOT);
        int at = normalized.lastIndexOf('@');
        if (at <= 0 || at == normalized.length() - 1) return null;
        return providers.selectOne(new LambdaQueryWrapper<DenSsoProviderEntity>()
                .eq(DenSsoProviderEntity::getEmailDomain, normalized.substring(at + 1))
                .eq(DenSsoProviderEntity::getProtocol, "oidc")
                .eq(DenSsoProviderEntity::getEnabledFlag, true));
    }

    /** 组织强制单点登录时，普通密码和邮件验证码均不得签发会话。 */
    public void requireLocalLoginAllowed(String email) {
        var provider = findEnabled(email);
        if (provider != null && Boolean.TRUE.equals(provider.getEnforcedFlag())) {
            throw new DenApiException(403, "sso_required", "请使用企业单点登录");
        }
    }
}
