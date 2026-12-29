package com.haoz.openwork.den.module.org.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.dao.DenOrganizationInviteDao;
import com.haoz.openwork.den.module.org.dao.DenOrganizationMemberDao;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationInviteEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import com.haoz.openwork.gateway.api.GatewayKeyFacade;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.base.module.support.securityprotect.service.SecurityPasswordService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 多租户组织、成员角色与邀请核心服务。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Service
@RequiredArgsConstructor
public class DenOrganizationService implements DenOrganizationFacade {

    private static final Set<String> VALID_ROLES = Set.of("owner", "admin", "member");
    private static final Set<String> INVITE_ROLES = Set.of("admin", "member");
    private static final int DEFAULT_INVITE_EXPIRE_DAYS = 7;

    private final DenOrganizationDao organizationDao;
    private final org.mybatis.spring.SqlSessionTemplate sqlSession;
    private final DenUserDao userDao;
    private final DenOrganizationMemberDao memberDao;
    private final DenOrganizationInviteDao inviteDao;
    private final GatewayKeyFacade gatewayKeyFacade;
    private final ObjectMapper objectMapper;
    private final org.springframework.context.ApplicationEventPublisher events;

    /** 组织行作为策略写入和敏感操作交接的共同串行化点。 */
    @Override
    public void lockPolicy(String organizationId, boolean exclusive) {
        sqlSession.clearCache();
        var org = organizationDao.selectOne(new LambdaQueryWrapper<DenOrganizationEntity>()
                .select(DenOrganizationEntity::getId).eq(DenOrganizationEntity::getId, organizationId)
                .last(exclusive ? "FOR UPDATE" : "FOR SHARE"));
        if (org == null) throw DenApiException.notFound("组织不存在");
    }

    /** 只包含最后一次校验和提交，不等待模型回包。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public <T> T dispatch(String organizationId, java.util.function.Supplier<T> submit) {
        lockPolicy(organizationId, false);
        requireActiveOrganization(organizationId);
        return submit.get();
    }

    /** 绑定组织被删除或暂停后不再允许管理访问。 */
    @Override
    public boolean isActiveOrganization(String organizationId) {
        sqlSession.clearCache();
        var org = organizationDao.selectById(organizationId);
        return org != null && "active".equals(org.getStatus());
    }

    /** 只接受 JSON 布尔值 true，缺组织、停用和异常配置都不得放行。 */
    @Override
    public ManagedWork managedWork(String organizationId) {
        return resourceFeatures(organizationId).mode();
    }

    /** 原有组织默认保留审批接口，受管试点和非布尔开关不得回落到旧权限。 */
    @Override
    public boolean toolApprovalsEnabled(String organizationId) {
        if (managedWork(organizationId) != ManagedWork.LEGACY) return false;
        try {
            var org = organizationDao.selectById(organizationId);
            var flags = objectMapper.readTree(org.getFeatureFlagsJson());
            return !flags.has("toolPermissions") || flags.get("toolPermissions").booleanValue();
        } catch (JsonProcessingException invalid) {
            return false;
        }
    }

    /** 旧组织保留原非受管功能，新能力必须同时通过总开关及单项布尔开关。 */
    @Override
    public ResourceFeatures resourceFeatures(String organizationId) {
        var off = new ResourceFeatures(ManagedWork.DISABLED, false, false);
        sqlSession.clearCache();
        if (StringUtils.isBlank(organizationId)) return off;
        var org = organizationDao.selectById(organizationId);
        if (org == null || !"active".equals(org.getStatus()) || org.getFeatureFlagsJson() == null) return off;
        try {
            var flags = objectMapper.readTree(org.getFeatureFlagsJson());
            if (flags == null || !flags.isObject()) return off;
            if (!flags.has("managedWork")) return new ResourceFeatures(ManagedWork.LEGACY, false, false);
            var work = flags.path("managedWork");
            if (!work.path("knowledgeChat").booleanValue()) return off;
            return new ResourceFeatures(ManagedWork.KNOWLEDGE, work.path("templates").booleanValue(),
                    work.path("skills").booleanValue());
        } catch (JsonProcessingException invalid) {
            return off;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DenOrganizationEntity createOrganization(
            String slug,
            String name,
            Integer seatLimit,
            String ownerEmail,
            String ownerDisplayName,
            String ownerRawPassword,
            Long createUserId
    ) {
        String normalizedSlug = normalizeSlug(slug);
        if (StringUtils.isBlank(name)) {
            throw DenApiException.badRequest("invalid_org_name", "组织名称不能为空");
        }
        int seats = (seatLimit == null || seatLimit <= 0) ? 50 : seatLimit;

        Long slugExists = organizationDao.selectCount(new LambdaQueryWrapper<DenOrganizationEntity>()
                .eq(DenOrganizationEntity::getSlug, normalizedSlug));
        if (slugExists != null && slugExists > 0) {
            throw DenApiException.conflict("org_slug_exists", "组织标识已存在: " + normalizedSlug);
        }

        DenOrganizationEntity org = new DenOrganizationEntity();
        org.setId(UlidGenerator.nextId("org"));
        org.setSlug(normalizedSlug);
        org.setName(name.trim());
        org.setStatus("active");
        org.setSeatLimit(seats);
        org.setFeatureFlagsJson("{\"cloudInstance\":false,\"workbot\":false,\"cloudAutomations\":false}");
        org.setCreateUserId(createUserId);
        organizationDao.insert(org);

        DenUserEntity owner = findOrCreateUser(ownerEmail, ownerDisplayName, ownerRawPassword);
        if (owner.getActiveOrgId() == null) {
            owner.setActiveOrgId(org.getId());
            userDao.updateById(owner);
        }

        DenOrganizationMemberEntity member = new DenOrganizationMemberEntity();
        member.setId(UlidGenerator.nextId("mem"));
        member.setOrganizationId(org.getId());
        member.setUserId(owner.getId());
        member.setRole("owner");
        member.setStatus("active");
        member.setJoinedAt(LocalDateTime.now());
        memberDao.insert(member);

        return org;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String inviteMember(String organizationId, String email, String role, String invitedBy) {
        DenOrganizationEntity org = requireActiveOrganization(organizationId);
        String normalizedEmail = normalizeEmail(email);
        String targetRole = StringUtils.isBlank(role) ? "member" : role.trim().toLowerCase(Locale.ROOT);
        if (!INVITE_ROLES.contains(targetRole)) {
            throw DenApiException.badRequest("invalid_role", "邀请角色仅支持 admin 或 member");
        }

        // 检查是否已存在有效成员
        DenUserEntity existingUser = findUserByEmail(normalizedEmail);
        if (existingUser != null) {
            DenOrganizationMemberEntity existingMember = findMember(org.getId(), existingUser.getId());
            if (existingMember != null && "active".equals(existingMember.getStatus())) {
                throw DenApiException.conflict("member_already_exists", "该用户已是组织有效成员");
            }
        }

        // 检查席位是否已满
        assertSeatAvailable(org);

        // 防止重复待处理邀请
        Long pendingCount = inviteDao.selectCount(new LambdaQueryWrapper<DenOrganizationInviteEntity>()
                .eq(DenOrganizationInviteEntity::getOrganizationId, org.getId())
                .eq(DenOrganizationInviteEntity::getEmail, normalizedEmail)
                .eq(DenOrganizationInviteEntity::getStatus, "pending")
                .gt(DenOrganizationInviteEntity::getExpiresAt, LocalDateTime.now()));
        if (pendingCount != null && pendingCount > 0) {
            throw DenApiException.conflict("invite_already_pending", "该邮箱已有待处理的有效邀请");
        }

        String rawToken = TokenHashUtil.generateToken("inv_");
        DenOrganizationInviteEntity invite = new DenOrganizationInviteEntity();
        invite.setId(UlidGenerator.nextId("inv"));
        invite.setOrganizationId(org.getId());
        invite.setEmail(normalizedEmail);
        invite.setRole(targetRole);
        invite.setTokenHash(TokenHashUtil.sha256Hex(rawToken));
        invite.setStatus("pending");
        invite.setExpiresAt(LocalDateTime.now().plusDays(DEFAULT_INVITE_EXPIRE_DAYS));
        invite.setInvitedBy(invitedBy);
        inviteDao.insert(invite);

        return rawToken;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DenOrganizationMemberEntity acceptInvite(String rawInviteToken, String displayName, String rawPassword) {
        if (StringUtils.isBlank(rawInviteToken)) {
            throw DenApiException.badRequest("invalid_invite", "邀请令牌不能为空");
        }
        String hash = TokenHashUtil.sha256Hex(rawInviteToken.trim());
        DenOrganizationInviteEntity invite = inviteDao.selectOne(new LambdaQueryWrapper<DenOrganizationInviteEntity>()
                .eq(DenOrganizationInviteEntity::getTokenHash, hash));
        if (invite == null || !"pending".equals(invite.getStatus())) {
            throw DenApiException.notFound("邀请不存在或已失效");
        }
        if (invite.getExpiresAt().isBefore(LocalDateTime.now())) {
            invite.setStatus("expired");
            inviteDao.updateById(invite);
            throw DenApiException.badRequest("invite_expired", "邀请已过期");
        }

        lockPolicy(invite.getOrganizationId(), true);
        DenOrganizationEntity org = requireActiveOrganization(invite.getOrganizationId());
        assertSeatAvailable(org);

        DenUserEntity user = findOrCreateUser(invite.getEmail(), displayName, rawPassword);
        if (user.getActiveOrgId() == null) {
            user.setActiveOrgId(org.getId());
            userDao.updateById(user);
        }

        DenOrganizationMemberEntity member = findMember(org.getId(), user.getId());
        if (member == null) {
            member = new DenOrganizationMemberEntity();
            member.setId(UlidGenerator.nextId("mem"));
            member.setOrganizationId(org.getId());
            member.setUserId(user.getId());
            member.setRole(invite.getRole());
            member.setStatus("active");
            member.setJoinedAt(LocalDateTime.now());
            memberDao.insert(member);
        } else {
            if (!"revoked".equals(member.getStatus())) throw DenApiException.conflict("member_already_exists", "成员状态已变化");
            // 历史数据也必须先完成清理，再允许激活。任一清理失败则整个激活事务回滚。
            revokeAccess(org.getId(), user.getId(), member.getRole());
            member.setRole(invite.getRole());
            member.setStatus("active");
            member.setRevokedAt(null);
            member.setJoinedAt(LocalDateTime.now());
            memberDao.update(null, new LambdaUpdateWrapper<DenOrganizationMemberEntity>()
                    .eq(DenOrganizationMemberEntity::getId, member.getId())
                    .set(DenOrganizationMemberEntity::getRole, member.getRole())
                    .set(DenOrganizationMemberEntity::getJoinedAt, member.getJoinedAt())
                    .set(DenOrganizationMemberEntity::getStatus, "active")
                    .set(DenOrganizationMemberEntity::getRevokedAt, null));
        }

        invite.setStatus("accepted");
        inviteDao.updateById(invite);
        return member;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateMemberRole(String organizationId, String userId, String newRole) {
        lockPolicy(organizationId, true);
        requireActiveOrganization(organizationId);
        String targetRole = StringUtils.isBlank(newRole) ? "" : newRole.trim().toLowerCase(Locale.ROOT);
        if (!VALID_ROLES.contains(targetRole)) {
            throw DenApiException.badRequest("invalid_role", "非法角色: " + newRole);
        }
        DenOrganizationMemberEntity member = requireActiveMembership(organizationId, userId);
        String before = member.getRole();
        if (targetRole.equals(before)) return;
        member.setRole(targetRole);
        memberDao.updateById(member);
        events.publishEvent(new AccessChange(organizationId, userId, before, targetRole));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revokeMember(String organizationId, String userId) {
        lockPolicy(organizationId, true);
        requireActiveOrganization(organizationId);
        DenOrganizationMemberEntity member = findMember(organizationId, userId);
        if (member == null) {
            throw DenApiException.notFound("组织成员不存在");
        }
        if ("revoked".equals(member.getStatus())) {
            return;
        }
        member.setStatus("revoked");
        member.setRevokedAt(LocalDateTime.now());
        memberDao.updateById(member);

        revokeAccess(organizationId, userId, member.getRole());
    }

    /** 撤销与再入职使用相同的幂等清理。 */
    private void revokeAccess(String organizationId, String userId, String role) {
        events.publishEvent(new AccessChange(organizationId, userId, role, null));
        gatewayKeyFacade.revokeKeysByMember(organizationId, userId);
    }

    @Override
    public DenOrganizationMemberEntity requireActiveMembership(String organizationId, String userId) {
        // 重新判权不复用事务内上一次加载的成员或账号状态。
        sqlSession.clearCache();
        if (StringUtils.isBlank(organizationId) || StringUtils.isBlank(userId)) {
            throw DenApiException.forbidden("当前用户无权访问该组织");
        }
        requireActiveOrganization(organizationId);
        DenOrganizationMemberEntity member = findMember(organizationId, userId);
        DenUserEntity user = userDao.selectById(userId);
        if (member == null || !"active".equals(member.getStatus()) || member.getRevokedAt() != null
                || !VALID_ROLES.contains(member.getRole()) || user == null || !"active".equals(user.getStatus())) {
            throw DenApiException.forbidden("当前用户无权访问该组织");
        }
        return member;
    }

    @Override
    public List<DenOrganizationEntity> listActiveOrganizationsForUser(String userId) {
        List<DenOrganizationMemberEntity> memberships = memberDao.selectList(
                new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                        .eq(DenOrganizationMemberEntity::getUserId, userId)
                        .eq(DenOrganizationMemberEntity::getStatus, "active"));
        if (memberships.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> orgIds = memberships.stream().map(DenOrganizationMemberEntity::getOrganizationId).toList();
        return organizationDao.selectList(new LambdaQueryWrapper<DenOrganizationEntity>()
                .in(DenOrganizationEntity::getId, orgIds)
                .eq(DenOrganizationEntity::getStatus, "active"));
    }

    @Override
    public List<DenOrganizationEntity> listOrganizations(String keyword) {
        LambdaQueryWrapper<DenOrganizationEntity> wrapper = new LambdaQueryWrapper<DenOrganizationEntity>()
                .orderByDesc(DenOrganizationEntity::getCreateTime);
        if (StringUtils.isNotBlank(keyword)) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(DenOrganizationEntity::getName, kw)
                    .or().like(DenOrganizationEntity::getSlug, kw));
        }
        return organizationDao.selectList(wrapper);
    }

    @Override
    public long countActiveMembers(String organizationId) {
        Long count = memberDao.selectCount(new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                .eq(DenOrganizationMemberEntity::getOrganizationId, organizationId)
                .eq(DenOrganizationMemberEntity::getStatus, "active"));
        return count != null ? count : 0L;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DenOrganizationEntity updateOrganization(String organizationId, String name, String status, Integer seatLimit) {
        lockPolicy(organizationId, true);
        DenOrganizationEntity org = organizationDao.selectById(organizationId);
        if (org == null) {
            throw DenApiException.notFound("组织不存在");
        }
        if (StringUtils.isNotBlank(name)) {
            org.setName(name.trim());
        }
        if (StringUtils.isNotBlank(status)) {
            String normalizedStatus = status.trim().toLowerCase(Locale.ROOT);
            if (!Set.of("active", "suspended", "archived").contains(normalizedStatus)) {
                throw DenApiException.badRequest("invalid_status", "不支持的组织状态: " + status);
            }
            if ("active".equals(org.getStatus()) && !"active".equals(normalizedStatus)) {
                events.publishEvent(new AccessChange(organizationId, null, null, null));
                gatewayKeyFacade.revokeKeysByOrganization(organizationId);
            }
            org.setStatus(normalizedStatus);
        }
        if (seatLimit != null && seatLimit > 0) {
            org.setSeatLimit(seatLimit);
        }
        org.setUpdateTime(LocalDateTime.now());
        organizationDao.updateById(org);
        return org;
    }

    @Override
    public List<MemberDetail> listOrganizationMembers(String organizationId) {
        List<DenOrganizationMemberEntity> members = memberDao.selectList(
                new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                        .eq(DenOrganizationMemberEntity::getOrganizationId, organizationId)
                        .orderByAsc(DenOrganizationMemberEntity::getJoinedAt));
        if (members.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> userIds = members.stream().map(DenOrganizationMemberEntity::getUserId).distinct().toList();
        java.util.Map<String, DenUserEntity> userMap = userDao.selectBatchIds(userIds).stream()
                .collect(java.util.stream.Collectors.toMap(DenUserEntity::getId, u -> u, (a, b) -> a));
        return members.stream().map(m -> {
            DenUserEntity u = userMap.get(m.getUserId());
            return new MemberDetail(
                    m.getId(),
                    m.getUserId(),
                    u != null ? u.getEmail() : "",
                    u != null ? u.getDisplayName() : "",
                    m.getRole(),
                    u == null || !"active".equals(u.getStatus()) ? "disabled"
                            : m.getRevokedAt() != null ? "revoked" : m.getStatus(),
                    m.getJoinedAt(),
                    m.getRevokedAt()
            );
        }).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resetMemberPassword(String organizationId, String userId, String newRawPassword) {
        if (StringUtils.isBlank(newRawPassword) || newRawPassword.trim().length() < 6) {
            throw DenApiException.badRequest("weak_password", "新密码长度至少 6 位");
        }
        requireActiveMembership(organizationId, userId);
        DenUserEntity user = userDao.selectById(userId);
        if (user == null) {
            throw DenApiException.notFound("员工账号不存在");
        }
        user.setPasswordHash(SecurityPasswordService.getEncryptPwd(newRawPassword.trim()));
        user.setUpdateTime(LocalDateTime.now());
        userDao.updateById(user);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DenUserEntity findOrCreateUser(String email, String displayName, String rawPassword) {
        String normalized = normalizeEmail(email);
        DenUserEntity existing = findUserByEmail(normalized);
        if (existing != null) {
            return existing;
        }
        return createUser(normalized, displayName, rawPassword);
    }

    /** 在已锁定组织策略的事务内办理首次 SSO 登录。已存在的邮箱只能使用本组织的有效成员身份。 */
    public void activateSsoMember(String organizationId, String email, String displayName) {
        var org = requireActiveOrganization(organizationId);
        DenUserEntity user = findUserByEmail(email);
        if (user == null) {
            assertSeatAvailable(org);
            user = createUser(email, displayName, null);
            var member = new DenOrganizationMemberEntity();
            member.setId(UlidGenerator.nextId("mem"));
            member.setOrganizationId(organizationId);
            member.setUserId(user.getId());
            member.setRole("member");
            member.setStatus("active");
            member.setJoinedAt(LocalDateTime.now());
            memberDao.insert(member);
        } else {
            requireActiveMembership(organizationId, user.getId());
        }
        user.setActiveOrgId(organizationId);
        userDao.updateById(user);
    }

    /** 新账号统一使用规范化邮箱；并发同邮箱创建由唯一约束拦截，不接管其他组织账号。 */
    private DenUserEntity createUser(String normalized, String displayName, String rawPassword) {
        DenUserEntity user = new DenUserEntity();
        user.setId(UlidGenerator.nextId("usr"));
        user.setEmail(normalized);
        user.setDisplayName(StringUtils.isBlank(displayName) ? normalized.substring(0, normalized.indexOf('@')) : displayName.trim());
        if (StringUtils.isNotBlank(rawPassword)) {
            user.setPasswordHash(SecurityPasswordService.getEncryptPwd(rawPassword));
        }
        user.setStatus("active");
        userDao.insert(user);
        return user;
    }

    public DenOrganizationEntity requireActiveOrganization(String organizationId) {
        DenOrganizationEntity org = organizationDao.selectById(organizationId);
        if (org == null || !"active".equals(org.getStatus())) {
            throw DenApiException.notFound("组织不存在或已停用");
        }
        return org;
    }

    private void assertSeatAvailable(DenOrganizationEntity org) {
        Long activeCount = memberDao.selectCount(new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                .eq(DenOrganizationMemberEntity::getOrganizationId, org.getId())
                .eq(DenOrganizationMemberEntity::getStatus, "active"));
        long current = activeCount == null ? 0L : activeCount;
        if (current >= org.getSeatLimit()) {
            throw DenApiException.conflict("seat_limit_exceeded", "组织成员席位已达上限: " + org.getSeatLimit());
        }
    }

    private DenUserEntity findUserByEmail(String normalizedEmail) {
        return userDao.selectOne(new LambdaQueryWrapper<DenUserEntity>()
                .eq(DenUserEntity::getEmail, normalizedEmail));
    }

    private DenOrganizationMemberEntity findMember(String organizationId, String userId) {
        return memberDao.selectOne(new LambdaQueryWrapper<DenOrganizationMemberEntity>()
                .eq(DenOrganizationMemberEntity::getOrganizationId, organizationId)
                .eq(DenOrganizationMemberEntity::getUserId, userId));
    }

    private String normalizeEmail(String email) {
        if (StringUtils.isBlank(email) || !email.contains("@")) {
            throw DenApiException.badRequest("invalid_email", "邮箱格式不正确");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizeSlug(String slug) {
        if (StringUtils.isBlank(slug)) {
            throw DenApiException.badRequest("invalid_slug", "组织标识不能为空");
        }
        String normalized = slug.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("^[a-z0-9][a-z0-9-]{1,62}$")) {
            throw DenApiException.badRequest("invalid_slug", "组织标识仅允许小写字母、数字和连字符");
        }
        return normalized;
    }
}
