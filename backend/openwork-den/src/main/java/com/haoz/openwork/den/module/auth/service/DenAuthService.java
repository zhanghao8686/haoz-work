package com.haoz.openwork.den.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.config.DenSessionResolver;
import com.haoz.openwork.den.module.auth.dao.DenClientSessionDao;
import com.haoz.openwork.den.module.auth.domain.entity.DenClientSessionEntity;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.dao.DenOrganizationMemberDao;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.base.module.support.securityprotect.service.SecurityPasswordService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 控制面账号登录、会话签发与 Bearer 令牌解析服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class DenAuthService implements DenSessionResolver {

    private static final int SESSION_TTL_DAYS = 30;

    private final DenUserDao userDao;
    private final DenOrganizationDao organizationDao;
    private final DenOrganizationMemberDao memberDao;
    private final DenClientSessionDao sessionDao;
    private final DenOrganizationService organizationService;
    private final ObjectMapper objectMapper;

    /**
     * 邮箱密码登录并签发长期会话令牌。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> loginWithPassword(String email, String rawPassword, String clientType) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        DenUserEntity user = userDao.selectOne(new LambdaQueryWrapper<DenUserEntity>()
                .eq(DenUserEntity::getEmail, normalizedEmail));
        if (user == null || !"active".equals(user.getStatus()) || StringUtils.isBlank(user.getPasswordHash())) {
            throw DenApiException.unauthorized("邮箱或密码错误");
        }
        if (!SecurityPasswordService.matchesPwd(rawPassword, user.getPasswordHash())) {
            throw DenApiException.unauthorized("邮箱或密码错误");
        }

        List<DenOrganizationEntity> orgs = organizationService.listActiveOrganizationsForUser(user.getId());
        String resolvedOrgId = resolveActiveOrgId(user.getActiveOrgId(), orgs);

        user.setActiveOrgId(resolvedOrgId);
        user.setLastLoginAt(LocalDateTime.now());
        userDao.updateById(user);

        String rawToken = issueSession(user.getId(), resolvedOrgId, StringUtils.isBlank(clientType) ? "web" : clientType.trim());
        DenOrganizationEntity activeOrg = resolvedOrgId != null ? organizationDao.selectById(resolvedOrgId) : null;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", rawToken);
        result.put("user", buildUserPayload(user));
        result.put("activeOrgId", resolvedOrgId);
        result.put("organization", activeOrg != null ? buildOrgPayload(activeOrg, findActiveRole(activeOrg.getId(), user.getId())) : null);
        return result;
    }

    /**
     * 为指定用户与组织签发新的客户端会话并返回明文 Bearer 令牌。
     */
    @Transactional(rollbackFor = Exception.class)
    public String issueSession(String userId, String organizationId, String clientType) {
        String rawToken = TokenHashUtil.generateToken("ow_ses_");
        DenClientSessionEntity session = new DenClientSessionEntity();
        session.setId(UlidGenerator.nextId("ses"));
        session.setUserId(userId);
        session.setOrganizationId(organizationId);
        session.setTokenHash(TokenHashUtil.sha256Hex(rawToken));
        session.setClientType(StringUtils.isBlank(clientType) ? "desktop" : clientType);
        session.setExpiresAt(LocalDateTime.now().plusDays(SESSION_TTL_DAYS));
        session.setLastSeenAt(LocalDateTime.now());
        sessionDao.insert(session);
        return rawToken;
    }

    /**
     * 吊销指定会话。
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeSession(String sessionId) {
        sessionDao.update(null, new LambdaUpdateWrapper<DenClientSessionEntity>()
                .eq(DenClientSessionEntity::getId, sessionId)
                .isNull(DenClientSessionEntity::getRevokedAt)
                .set(DenClientSessionEntity::getRevokedAt, LocalDateTime.now()));
    }

    /**
     * 实现 DenSessionResolver：校验会话有效性、用户状态以及目标组织成员资格。
     */
    @Override
    public Optional<DenRequestContext> resolve(String rawToken, String headerOrgId) {
        String hash = TokenHashUtil.sha256Hex(rawToken);
        DenClientSessionEntity session = sessionDao.selectOne(new LambdaQueryWrapper<DenClientSessionEntity>()
                .eq(DenClientSessionEntity::getTokenHash, hash));
        if (session == null || session.getRevokedAt() != null || session.getExpiresAt().isBefore(LocalDateTime.now())) {
            return Optional.empty();
        }
        DenUserEntity user = userDao.selectById(session.getUserId());
        if (user == null || !"active".equals(user.getStatus())) {
            return Optional.empty();
        }

        String targetOrgId = StringUtils.isNotBlank(headerOrgId) ? headerOrgId.trim() : session.getOrganizationId();
        String role = null;
        if (StringUtils.isNotBlank(targetOrgId)) {
            DenOrganizationMemberEntity membership = organizationService.requireActiveMembership(targetOrgId, user.getId());
            role = membership.getRole();
        }

        return Optional.of(DenRequestContext.builder()
                .sessionId(session.getId())
                .userId(user.getId())
                .email(user.getEmail())
                .organizationId(targetOrgId)
                .role(role)
                .build());
    }

    /**
     * 查询当前登录用户信息（GET /v1/me）。
     */
    public Map<String, Object> getCurrentUserInfo(DenRequestContext ctx) {
        DenUserEntity user = userDao.selectById(ctx.getUserId());
        if (user == null) {
            throw DenApiException.unauthorized("用户不存在");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user", buildUserPayload(user));
        body.put("activeOrgId", ctx.getOrganizationId());
        return body;
    }

    /**
     * 查询当前用户所属有效组织列表（GET /v1/me/orgs）。
     */
    public Map<String, Object> listMyOrganizations(DenRequestContext ctx) {
        List<DenOrganizationEntity> orgs = organizationService.listActiveOrganizationsForUser(ctx.getUserId());
        List<Map<String, Object>> items = orgs.stream()
                .map(org -> buildOrgPayload(org, findActiveRole(org.getId(), ctx.getUserId())))
                .toList();
        String activeOrgId = ctx.getOrganizationId();
        String activeOrgSlug = orgs.stream()
                .filter(o -> o.getId().equals(activeOrgId))
                .map(DenOrganizationEntity::getSlug)
                .findFirst()
                .orElse(null);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orgs", items);
        body.put("activeOrgId", activeOrgId);
        body.put("activeOrgSlug", activeOrgSlug);
        return body;
    }

    /**
     * 切换当前活跃组织（POST/PUT /v1/me/active-organization）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> switchActiveOrganization(DenRequestContext ctx, String organizationId, String organizationSlug) {
        DenOrganizationEntity targetOrg = null;
        if (StringUtils.isNotBlank(organizationId)) {
            targetOrg = organizationDao.selectById(organizationId.trim());
        } else if (StringUtils.isNotBlank(organizationSlug)) {
            targetOrg = organizationDao.selectOne(new LambdaQueryWrapper<DenOrganizationEntity>()
                    .eq(DenOrganizationEntity::getSlug, organizationSlug.trim().toLowerCase(Locale.ROOT)));
        }
        if (targetOrg == null || !"active".equals(targetOrg.getStatus())) {
            throw DenApiException.notFound("目标组织不存在或已停用");
        }
        DenOrganizationMemberEntity membership = organizationService.requireActiveMembership(targetOrg.getId(), ctx.getUserId());

        userDao.update(null, new LambdaUpdateWrapper<DenUserEntity>()
                .eq(DenUserEntity::getId, ctx.getUserId())
                .set(DenUserEntity::getActiveOrgId, targetOrg.getId()));
        sessionDao.update(null, new LambdaUpdateWrapper<DenClientSessionEntity>()
                .eq(DenClientSessionEntity::getId, ctx.getSessionId())
                .set(DenClientSessionEntity::getOrganizationId, targetOrg.getId()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("activeOrgId", targetOrg.getId());
        body.put("activeOrgSlug", targetOrg.getSlug());
        body.put("organization", buildOrgPayload(targetOrg, membership.getRole()));
        return body;
    }

    /**
     * 获取当前组织上下文与功能开关（GET /v1/org）。
     */
    public Map<String, Object> getCurrentOrganizationContext(DenRequestContext ctx) {
        if (StringUtils.isBlank(ctx.getOrganizationId())) {
            throw DenApiException.notFound("当前会话未绑定活跃组织");
        }
        DenOrganizationEntity org = organizationService.requireActiveOrganization(ctx.getOrganizationId());
        DenOrganizationMemberEntity membership = organizationService.requireActiveMembership(org.getId(), ctx.getUserId());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("organization", buildOrgPayload(org, membership.getRole()));
        body.put("role", membership.getRole());
        body.put("featureFlags", parseFeatureFlags(org.getFeatureFlagsJson()));
        return body;
    }

    public Map<String, Object> buildUserPayload(DenUserEntity user) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("id", user.getId());
        u.put("email", user.getEmail());
        u.put("name", user.getDisplayName());
        u.put("displayName", user.getDisplayName());
        return u;
    }

    public Map<String, Object> buildOrgPayload(DenOrganizationEntity org, String role) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", org.getId());
        o.put("slug", org.getSlug());
        o.put("name", org.getName());
        o.put("status", org.getStatus());
        if (role != null) {
            o.put("role", role);
        }
        return o;
    }

    private String findActiveRole(String orgId, String userId) {
        DenOrganizationMemberEntity m = memberDao.selectOne(new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                .eq(DenOrganizationMemberEntity::getOrganizationId, orgId)
                .eq(DenOrganizationMemberEntity::getUserId, userId)
                .eq(DenOrganizationMemberEntity::getStatus, "active"));
        return m != null ? m.getRole() : null;
    }

    private String resolveActiveOrgId(String currentActiveOrgId, List<DenOrganizationEntity> orgs) {
        if (orgs.isEmpty()) {
            return null;
        }
        if (currentActiveOrgId != null && orgs.stream().anyMatch(o -> o.getId().equals(currentActiveOrgId))) {
            return currentActiveOrgId;
        }
        return orgs.get(0).getId();
    }

    private Map<String, Object> parseFeatureFlags(String json) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("cloudInstance", false);
        defaults.put("workbot", false);
        defaults.put("cloudAutomations", false);
        if (StringUtils.isBlank(json)) {
            return defaults;
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, new TypeReference<>() {});
            defaults.putAll(parsed);
        } catch (Exception ignored) {
            // 保留安全默认值
        }
        return defaults;
    }
}
