package com.haoz.openwork.den;

import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import net.lab1024.sa.admin.AdminApplication;
import net.lab1024.sa.admin.module.business.openwork.controller.AdminOpenworkDenController;
import net.lab1024.sa.admin.module.business.openwork.domain.vo.AdminOrgVO;
import net.lab1024.sa.admin.module.business.openwork.interceptor.AdminOrgScopeInterceptor;
import net.lab1024.sa.admin.module.system.login.domain.RequestEmployee;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证方案 B（SmartAdmin 员工绑定 bound_org_id + AdminOrgScopeInterceptor 多租户隔离拦截器）。
 *
 * @author haoz
 * @date 2026-12-16
 */
@SpringBootTest(classes = AdminApplication.class)
class AdminOrgScopeIsolationTest {

    @Autowired
    private DenOrganizationDao organizationDao;

    @Autowired
    private AdminOrgScopeInterceptor interceptor;

    @Autowired
    private AdminOpenworkDenController denController;

    @AfterEach
    void cleanupRequestUser() {
        SmartRequestUtil.remove();
    }

    @Test
    void shouldIsolateTenantAdminAndAllowPlatformSuperAdmin() {
        String orgA = UlidGenerator.nextId("org_ta");
        String orgB = UlidGenerator.nextId("org_tb");
        insertTestOrg(orgA, "租户 A", "active");
        insertTestOrg(orgB, "租户 B", "active");

        try {
            // 1. 平台超管（boundOrgId = null）：访问任意组织和创建组织均放行
            RequestEmployee superAdmin = new RequestEmployee();
            superAdmin.setEmployeeId(1L);
            superAdmin.setActualName("SuperAdmin");
            superAdmin.setAdministratorFlag(true);
            superAdmin.setBoundOrgId(null);
            SmartRequestUtil.setRequestUser(superAdmin);

            assertTrue(callInterceptor("/admin/openwork/den/org/" + orgA + "/kbs", orgA));
            assertTrue(callInterceptor("/admin/openwork/den/org/" + orgB + "/kbs", orgB));
            assertTrue(callInterceptor("/admin/openwork/den/org/create", null));

            // 2. 企业租户管理员（boundOrgId = orgA）：仅允许访问 orgA
            RequestEmployee tenantAdmin = new RequestEmployee();
            tenantAdmin.setEmployeeId(2L);
            tenantAdmin.setActualName("TenantAdminA");
            tenantAdmin.setAdministratorFlag(false);
            tenantAdmin.setBoundOrgId(orgA);
            SmartRequestUtil.setRequestUser(tenantAdmin);

            assertTrue(callInterceptor("/admin/openwork/den/org/" + orgA + "/kbs", orgA), "应允许访问绑定组织 A");
            assertFalse(callInterceptor("/admin/openwork/den/org/" + orgB + "/kbs", orgB), "应拦截跨组织访问 B");
            assertFalse(callInterceptor("/admin/openwork/den/org/create", null), "应拦截租户管理员新建组织");
            assertFalse(callInterceptor("/admin/openwork/gateway/ops/rotate-master-key", null), "应拦截平台级密钥轮换");

            // listOrganizations 仅返回 orgA 1 条记录
            ResponseDTO<List<AdminOrgVO>> listResp = denController.listOrganizations(null);
            assertTrue(listResp.getOk());
            assertEquals(1, listResp.getData().size());
            assertEquals(orgA, listResp.getData().get(0).getId());

            // 3. 平台停用 orgA 后，租户管理员自动被拦截
            DenOrganizationEntity disablePatch = organizationDao.selectById(orgA);
            disablePatch.setStatus("suspended");
            organizationDao.updateById(disablePatch);
            assertFalse(callInterceptor("/admin/openwork/den/org/" + orgA + "/kbs", orgA), "停用组织后应阻断其租户管理员");
        } finally {
            organizationDao.deleteById(orgA);
            organizationDao.deleteById(orgB);
        }
    }

    private boolean callInterceptor(String uri, String orgIdVar) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        if (orgIdVar != null) {
            req.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("orgId", orgIdVar));
        }
        MockHttpServletResponse resp = new MockHttpServletResponse();
        return interceptor.preHandle(req, resp, new Object());
    }

    private void insertTestOrg(String id, String name, String status) {
        DenOrganizationEntity e = new DenOrganizationEntity();
        e.setId(id);
        e.setSlug(id.toLowerCase());
        e.setName(name);
        e.setStatus(status);
        e.setSeatLimit(50);
        e.setCreateTime(LocalDateTime.now());
        e.setUpdateTime(LocalDateTime.now());
        organizationDao.insert(e);
    }
}
