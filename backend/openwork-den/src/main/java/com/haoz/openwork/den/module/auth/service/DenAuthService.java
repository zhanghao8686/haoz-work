package com.haoz.openwork.den.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenSessionFacade;
import com.haoz.openwork.den.config.DenSessionResolver;
import com.haoz.openwork.den.module.auth.dao.DenClientSessionDao;
import com.haoz.openwork.den.module.auth.domain.entity.DenClientSessionEntity;
import com.haoz.openwork.den.module.auth.domain.vo.DenCurrentOrgVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenLoginVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenMeOrgsVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenMeVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenOrgSummaryVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenSwitchOrgVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenUserVO;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.dao.DenOrganizationMemberDao;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.sso.service.DenSsoPolicy;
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
public class DenAuthService implements DenSessionResolver, DenSessionFacade {

    private static final int SESSION_TTL_DAYS = 30;

    private final DenSsoPolicy ssoPolicy;
    private final DenUserDao userDao;
    private final DenOrganizationDao organizationDao;
    private final DenOrganizationMemberDao memberDao;
    private final DenClientSessionDao sessionDao;
    private final org.mybatis.spring.SqlSessionTemplate sqlSession;
    private final DenOrganizationService organizationService;
    private final ObjectMapper objectMapper;

    /**
     * 邮箱密码登录并签发长期会话令牌。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenLoginVO loginWithPassword(String email, String rawPassword, String clientType) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        ssoPolicy.requireLocalLoginAllowed(normalizedEmail);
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

        return DenLoginVO.builder()
                .token(rawToken)
                .user(buildUserVO(user))
                .activeOrgId(resolvedOrgId)
                .organization(activeOrg != null ? buildOrgVO(activeOrg, findActiveRole(activeOrg.getId(), user.getId())) : null)
                .build();
    }

    /**
     * 为指定用户与组织签发新的客户端会话并返回明文 Bearer 令牌。
     */
    @Transactional(rollbackFor = Exception.class)
    public String issueSession(String userId, String organizationId, String clientType) {
        if (organizationId != null) {
            organizationService.lockPolicy(organizationId, false);
            organizationService.requireActiveMembership(organizationId, userId);
        }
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
     * 邮箱已通过验证码或单点登录核验后直接签发长期会话令牌。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenLoginVO loginByVerifiedEmail(String email, String clientType) {
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        DenUserEntity user = userDao.selectOne(new LambdaQueryWrapper<DenUserEntity>()
                .eq(DenUserEntity::getEmail, normalizedEmail));
        if (user == null || !"active".equals(user.getStatus())) {
            throw DenApiException.unauthorized("账号不存在或已停用");
        }
        List<DenOrganizationEntity> orgs = organizationService.listActiveOrganizationsForUser(user.getId());
        String resolvedOrgId = resolveActiveOrgId(user.getActiveOrgId(), orgs);

        user.setActiveOrgId(resolvedOrgId);
        user.setLastLoginAt(LocalDateTime.now());
        userDao.updateById(user);

        String rawToken = issueSession(user.getId(), resolvedOrgId, StringUtils.isBlank(clientType) ? "web" : clientType.trim());
        DenOrganizationEntity activeOrg = resolvedOrgId != null ? organizationDao.selectById(resolvedOrgId) : null;

        return DenLoginVO.builder()
                .token(rawToken)
                .user(buildUserVO(user))
                .activeOrgId(resolvedOrgId)
                .organization(activeOrg != null ? buildOrgVO(activeOrg, findActiveRole(activeOrg.getId(), user.getId())) : null)
                .build();
    }

    /**
     * 按明文 Bearer 令牌吊销对应会话（用于 /api/auth/sign-out 兼容退出登录）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeSessionByRawToken(String rawToken) {
        if (StringUtils.isBlank(rawToken)) {
            return;
        }
        String tokenHash = TokenHashUtil.sha256Hex(rawToken.trim());
        sessionDao.update(null, new LambdaUpdateWrapper<DenClientSessionEntity>()
                .eq(DenClientSessionEntity::getTokenHash, tokenHash)
                .isNull(DenClientSessionEntity::getRevokedAt)
                .set(DenClientSessionEntity::getRevokedAt, LocalDateTime.now()));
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
        // 同一事务再次鉴权时，也必须看到数据库已提交的吊销状态。
        sqlSession.clearCache();
        String hash = TokenHashUtil.sha256Hex(rawToken);
        DenClientSessionEntity session = sessionDao.selectOne(new LambdaQueryWrapper<DenClientSessionEntity>()
                .eq(DenClientSessionEntity::getTokenHash, hash));
        if (session == null || session.getRevokedAt() != null || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(LocalDateTime.now())) {
            return Optional.empty();
        }
        DenUserEntity user = userDao.selectById(session.getUserId());
        if (user == null || !"active".equals(user.getStatus())) {
            return Optional.empty();
        }

        String targetOrgId = StringUtils.isNotBlank(headerOrgId) ? headerOrgId.trim() : session.getOrganizationId();
        String role = null;
        String memberId = null;
        if (StringUtils.isNotBlank(targetOrgId)) {
            DenOrganizationMemberEntity membership = organizationService.requireActiveMembership(targetOrgId, user.getId());
            role = membership.getRole();
            memberId = membership.getId();
        }

        LocalDateTime now = LocalDateTime.now();
        if (session.getLastSeenAt().isBefore(now.minusMinutes(1))) {
            sessionDao.update(null, new LambdaUpdateWrapper<DenClientSessionEntity>()
                    .eq(DenClientSessionEntity::getId, session.getId())
                    .isNull(DenClientSessionEntity::getRevokedAt)
                    .lt(DenClientSessionEntity::getLastSeenAt, now.minusMinutes(1))
                    .set(DenClientSessionEntity::getLastSeenAt, now));
        }
        return Optional.of(DenRequestContext.builder()
                .sessionId(session.getId())
                .userId(user.getId())
                .email(user.getEmail())
                .organizationId(targetOrgId)
                .orgMemberId(memberId)
                .role(role)
                .build());
    }

    /** 离职和组织停用吊销绑定终端；变更角色仍以现有会话重新判权。 */
    @org.springframework.context.event.EventListener
    public void revokeLogins(com.haoz.openwork.den.api.DenOrganizationFacade.AccessChange change) {
        if (change.currentRole() != null) return;
        sessionDao.update(null, new LambdaUpdateWrapper<DenClientSessionEntity>()
                .eq(DenClientSessionEntity::getOrganizationId, change.organizationId())
                .eq(change.userId() != null, DenClientSessionEntity::getUserId, change.userId())
                .isNull(DenClientSessionEntity::getRevokedAt)
                .set(DenClientSessionEntity::getRevokedAt, LocalDateTime.now()));
    }

    /** 登录终端与组织切换绑定，不能用另一组织尚未切换的会话代报。 */
    @Override
    public void lockSession(DenRequestContext identity) {
        var session = sessionDao.selectOne(new LambdaQueryWrapper<DenClientSessionEntity>()
                .select(DenClientSessionEntity::getId)
                .eq(DenClientSessionEntity::getId, identity.getSessionId())
                .eq(DenClientSessionEntity::getUserId, identity.getUserId())
                .eq(DenClientSessionEntity::getOrganizationId, identity.getOrganizationId())
                .isNull(DenClientSessionEntity::getRevokedAt)
                .gt(DenClientSessionEntity::getExpiresAt, LocalDateTime.now()).last("FOR UPDATE"));
        if (session == null) {
            throw DenApiException.unauthorized("请重新选择组织并登录");
        }
    }

    /** 仅查询活跃终端投影，不返回认证数据。 */
    @Override
    public List<Login> activeLogins(String organizationId) {
        return sessionDao.selectList(new LambdaQueryWrapper<DenClientSessionEntity>()
                        .select(DenClientSessionEntity::getId, DenClientSessionEntity::getUserId, DenClientSessionEntity::getLastSeenAt)
                        .eq(DenClientSessionEntity::getOrganizationId, organizationId)
                        .isNull(DenClientSessionEntity::getRevokedAt).gt(DenClientSessionEntity::getExpiresAt, LocalDateTime.now())
                        .orderByAsc(DenClientSessionEntity::getId))
                .stream().map(s -> new Login(s.getId(), s.getUserId(),
                        s.getLastSeenAt().atZone(java.time.ZoneId.systemDefault()).toInstant())).toList();
    }

    /**
     * 查询当前登录用户信息（GET /v1/me）。
     */
    public DenMeVO getCurrentUserInfo(DenRequestContext ctx) {
        DenUserEntity user = userDao.selectById(ctx.getUserId());
        if (user == null) {
            throw DenApiException.unauthorized("用户不存在");
        }
        return DenMeVO.builder()
                .user(buildUserVO(user))
                .activeOrgId(ctx.getOrganizationId())
                .build();
    }

    /**
     * 查询当前用户所属有效组织列表（GET /v1/me/orgs）。
     */
    public DenMeOrgsVO listMyOrganizations(DenRequestContext ctx) {
        List<DenOrganizationEntity> orgs = organizationService.listActiveOrganizationsForUser(ctx.getUserId());
        List<DenOrgSummaryVO> items = orgs.stream()
                .map(org -> buildOrgVO(org, findActiveRole(org.getId(), ctx.getUserId())))
                .toList();
        String activeOrgId = ctx.getOrganizationId();
        String activeOrgSlug = orgs.stream()
                .filter(o -> o.getId().equals(activeOrgId))
                .map(DenOrganizationEntity::getSlug)
                .findFirst()
                .orElse(null);

        return DenMeOrgsVO.builder()
                .orgs(items)
                .activeOrgId(activeOrgId)
                .activeOrgSlug(activeOrgSlug)
                .build();
    }

    /**
     * 切换当前活跃组织（POST/PUT /v1/me/active-organization）。
     */
    @Transactional(rollbackFor = Exception.class)
    public DenSwitchOrgVO switchActiveOrganization(DenRequestContext ctx, String organizationId, String organizationSlug) {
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

        return DenSwitchOrgVO.builder()
                .activeOrgId(targetOrg.getId())
                .activeOrgSlug(targetOrg.getSlug())
                .organization(buildOrgVO(targetOrg, membership.getRole()))
                .build();
    }

    /**
     * 获取当前组织上下文与功能开关（GET /v1/org）。
     */
    public DenCurrentOrgVO getCurrentOrganizationContext(DenRequestContext ctx) {
        if (StringUtils.isBlank(ctx.getOrganizationId())) {
            throw DenApiException.notFound("当前会话未绑定活跃组织");
        }
        DenOrganizationEntity org = organizationService.requireActiveOrganization(ctx.getOrganizationId());
        DenOrganizationMemberEntity membership = organizationService.requireActiveMembership(org.getId(), ctx.getUserId());

        boolean admin = "owner".equals(membership.getRole()) || "admin".equals(membership.getRole());
        var directory = admin ? organizationService.listOrganizationMembers(org.getId()).stream()
                .filter(member -> "active".equals(member.status()))
                .map(member -> new DenCurrentOrgVO.DirectoryMember(member.memberId(),
                        new DenCurrentOrgVO.DirectoryUser(member.displayName(), member.email()))).toList()
                : List.<DenCurrentOrgVO.DirectoryMember>of();
        return DenCurrentOrgVO.builder()
                .members(directory)
                .features(Map.of("toolPermissions", organizationService.toolApprovalsEnabled(org.getId())))
                .organization(buildOrgVO(org, membership.getRole()))
                .currentMember(new DenCurrentOrgVO.CurrentMember(membership.getId(), ctx.getUserId()))
                .role(membership.getRole())
                .featureFlags(parseFeatureFlags(org.getFeatureFlagsJson()))
                .build();
    }

    public DenUserVO buildUserVO(DenUserEntity user) {
        return DenUserVO.builder()
                .id(user.getId())
                .email(user.getEmail())
                .name(user.getDisplayName())
                .displayName(user.getDisplayName())
                .build();
    }

    public DenOrgSummaryVO buildOrgVO(DenOrganizationEntity org, String role) {
        return DenOrgSummaryVO.builder()
                .id(org.getId())
                .slug(org.getSlug())
                .name(org.getName())
                .status(org.getStatus())
                .role(role)
                .build();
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
