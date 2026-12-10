package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import jakarta.annotation.Resource;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 多租户组织、成员角色、邀请入组、席位上限与撤权隔离真实 PostgreSQL 集成测试（T3.2）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@Transactional
class DenOrganizationServiceTest {

    @Resource
    private DenOrganizationFacade organizationFacade;

    @Test
    void shouldEnforceSeatLimitRevocationAndTenantIsolation() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        // 1. 创建组织 A（席位上限 2）和组织 B
        DenOrganizationEntity orgA = organizationFacade.createOrganization(
                "org-a-" + suffix, "组织 A", 2, "owner-a-" + suffix + "@test.local", "Owner A", "Pass1234!", 1L);
        DenOrganizationEntity orgB = organizationFacade.createOrganization(
                "org-b-" + suffix, "组织 B", 5, "owner-b-" + suffix + "@test.local", "Owner B", "Pass1234!", 1L);

        // 2. 邀请成员加入组织 A 并验证防重复邀请
        String inviteToken = organizationFacade.inviteMember(orgA.getId(), "member-a-" + suffix + "@test.local", "member", "owner");
        assertTrue(inviteToken.startsWith("inv_"));
        assertThrows(DenApiException.class, () ->
                organizationFacade.inviteMember(orgA.getId(), "member-a-" + suffix + "@test.local", "member", "owner"));

        DenOrganizationMemberEntity memberA = organizationFacade.acceptInvite(inviteToken, "Member A", "Pass1234!");
        assertEquals("member", memberA.getRole());
        assertEquals("active", memberA.getStatus());

        // 3. 席位已满（2/2），再邀请第 3 人必须被拦截
        DenApiException seatEx = assertThrows(DenApiException.class, () ->
                organizationFacade.inviteMember(orgA.getId(), "extra-" + suffix + "@test.local", "member", "owner"));
        assertEquals(409, seatEx.getHttpStatus());
        assertEquals("seat_limit_exceeded", seatEx.getCode());

        // 4. 跨租户隔离：组织 A 成员无权访问组织 B
        DenApiException isoEx = assertThrows(DenApiException.class, () ->
                organizationFacade.requireActiveMembership(orgB.getId(), memberA.getUserId()));
        assertEquals(403, isoEx.getHttpStatus());

        List<DenOrganizationEntity> visibleOrgs = organizationFacade.listActiveOrganizationsForUser(memberA.getUserId());
        assertEquals(1, visibleOrgs.size());
        assertEquals(orgA.getId(), visibleOrgs.get(0).getId());

        // 5. 调整角色与撤销成员资格
        organizationFacade.updateMemberRole(orgA.getId(), memberA.getUserId(), "admin");
        assertEquals("admin", organizationFacade.requireActiveMembership(orgA.getId(), memberA.getUserId()).getRole());

        organizationFacade.revokeMember(orgA.getId(), memberA.getUserId());
        DenApiException revokedEx = assertThrows(DenApiException.class, () ->
                organizationFacade.requireActiveMembership(orgA.getId(), memberA.getUserId()));
        assertEquals(403, revokedEx.getHttpStatus());
    }
}
