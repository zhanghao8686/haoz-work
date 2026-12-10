package com.haoz.openwork.den.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.dao.DenDesktopHandoffCodeDao;
import com.haoz.openwork.den.module.auth.domain.entity.DenDesktopHandoffCodeEntity;
import com.haoz.openwork.den.module.auth.domain.vo.DenHandoffCreateVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenHandoffExchangeVO;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 桌面端回跳换码（Desktop Handoff）服务：120 秒短时有效，原子更新防重放。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class DenDesktopHandoffService {

    private static final int HANDOFF_TTL_SECONDS = 120;
    private static final Set<String> ALLOWED_SCHEMES = Set.of("openwork", "haoz-work", "haozwork", "http", "https");

    private final DenDesktopHandoffCodeDao handoffDao;
    private final DenUserDao userDao;
    private final DenOrganizationDao organizationDao;
    private final DenOrganizationService organizationService;
    private final DenAuthService authService;

    /**
     * 为当前已登录的 Web 会话生成一次性桌面回跳授权码（TTL 120 秒）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenHandoffCreateVO createGrant(DenRequestContext ctx, String clientType) {
        String grant = TokenHashUtil.generateToken("ow_hnd_");
        LocalDateTime expiresAt = LocalDateTime.now().plusSeconds(HANDOFF_TTL_SECONDS);

        DenDesktopHandoffCodeEntity entity = new DenDesktopHandoffCodeEntity();
        entity.setCodeHash(TokenHashUtil.sha256Hex(grant));
        entity.setUserId(ctx.getUserId());
        entity.setOrganizationId(ctx.getOrganizationId());
        entity.setClientType(StringUtils.isBlank(clientType) ? "desktop" : clientType.trim());
        entity.setExpiresAt(expiresAt);
        handoffDao.insert(entity);

        return DenHandoffCreateVO.builder()
                .grant(grant)
                .expiresAt(expiresAt.toString())
                .build();
    }

    /**
     * 桌面端提交一次性 grant 换取长期会话令牌（原子消费，二次使用返回 401）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenHandoffExchangeVO exchangeGrant(String rawGrant) {
        if (StringUtils.isBlank(rawGrant)) {
            throw new DenApiException(401, "invalid_handoff_grant", "授权码不能为空");
        }
        String hash = TokenHashUtil.sha256Hex(rawGrant.trim());
        LocalDateTime now = LocalDateTime.now();

        // 原子消费防并发重放
        int updated = handoffDao.update(null, new LambdaUpdateWrapper<DenDesktopHandoffCodeEntity>()
                .eq(DenDesktopHandoffCodeEntity::getCodeHash, hash)
                .isNull(DenDesktopHandoffCodeEntity::getConsumedAt)
                .gt(DenDesktopHandoffCodeEntity::getExpiresAt, now)
                .set(DenDesktopHandoffCodeEntity::getConsumedAt, now));
        if (updated != 1) {
            throw new DenApiException(401, "invalid_handoff_grant", "授权码无效、已过期或已被使用");
        }

        DenDesktopHandoffCodeEntity record = handoffDao.selectById(hash);
        DenUserEntity user = userDao.selectById(record.getUserId());
        if (user == null || !"active".equals(user.getStatus())) {
            throw DenApiException.unauthorized("用户不存在或已禁用");
        }

        String orgId = record.getOrganizationId();
        DenOrganizationEntity org = null;
        String role = null;
        if (StringUtils.isNotBlank(orgId)) {
            org = organizationService.requireActiveOrganization(orgId);
            DenOrganizationMemberEntity membership = organizationService.requireActiveMembership(orgId, user.getId());
            role = membership.getRole();
        }

        String desktopToken = authService.issueSession(user.getId(), orgId, record.getClientType());

        return DenHandoffExchangeVO.builder()
                .user(authService.buildUserVO(user))
                .token(desktopToken)
                .organization(org != null ? authService.buildOrgVO(org, role) : null)
                .connectEnabled(true)
                .build();
    }

    /**
     * 校验登录页回跳 URI 协议白名单，防止开放重定向与 javascript: 协议注入。
     */
    public boolean isAllowedRedirectUri(String redirectUri) {
        if (StringUtils.isBlank(redirectUri)) {
            return true;
        }
        String trimmed = redirectUri.trim();
        int colon = trimmed.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        String scheme = trimmed.substring(0, colon).toLowerCase(Locale.ROOT);
        if (!ALLOWED_SCHEMES.contains(scheme)) {
            return false;
        }
        if ("http".equals(scheme) || "https".equals(scheme)) {
            String lower = trimmed.toLowerCase(Locale.ROOT);
            return lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost");
        }
        return true;
    }
}
