package net.lab1024.sa.admin.config;

import cn.hutool.core.util.IdUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import net.lab1024.sa.admin.module.system.employee.dao.EmployeeDao;
import net.lab1024.sa.admin.module.system.employee.domain.entity.EmployeeEntity;
import net.lab1024.sa.admin.module.system.employee.service.EmployeeService;
import net.lab1024.sa.admin.module.system.role.dao.RoleEmployeeDao;
import net.lab1024.sa.admin.module.system.role.domain.entity.RoleEmployeeEntity;
import net.lab1024.sa.base.module.support.securityprotect.service.SecurityPasswordService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 首个超级管理员环境变量幂等初始化器（避免在 SQL 中硬编码弱口令）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@Component
public class AdminBootstrapInitializer implements ApplicationRunner {

    private static final long ROOT_DEPARTMENT_ID = 1L;
    private static final long SUPER_ADMIN_ROLE_ID = 1L;

    @Value("${ADMIN_INIT_USERNAME:}")
    private String initUsername;

    @Value("${ADMIN_INIT_PASSWORD:}")
    private String initPassword;

    @Resource
    private EmployeeDao employeeDao;

    @Resource
    private RoleEmployeeDao roleEmployeeDao;

    @Resource
    private EmployeeService employeeService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) {
        if (StringUtils.isBlank(initUsername) || StringUtils.isBlank(initPassword)) {
            return;
        }
        String loginName = initUsername.trim();
        EmployeeEntity existing = employeeDao.getByLoginName(loginName, Boolean.FALSE);
        if (existing != null) {
            return;
        }

        String uid = IdUtil.fastSimpleUUID();
        String salted = employeeService.generateSaltPassword(initPassword, uid);

        EmployeeEntity admin = new EmployeeEntity();
        admin.setEmployeeUid(uid);
        admin.setLoginName(loginName);
        admin.setLoginPwd(SecurityPasswordService.getEncryptPwd(salted));
        admin.setActualName("系统超级管理员");
        admin.setGender(0);
        admin.setDepartmentId(ROOT_DEPARTMENT_ID);
        admin.setAdministratorFlag(Boolean.TRUE);
        admin.setDisabledFlag(Boolean.FALSE);
        admin.setDeletedFlag(Boolean.FALSE);
        admin.setRemark("由环境变量幂等初始化的超级管理员");
        employeeDao.insert(admin);

        RoleEmployeeEntity binding = new RoleEmployeeEntity();
        binding.setRoleId(SUPER_ADMIN_ROLE_ID);
        binding.setEmployeeId(admin.getEmployeeId());
        roleEmployeeDao.insert(binding);

        log.info("已从环境变量幂等初始化超级管理员账号: loginName={}, employeeId={}", loginName, admin.getEmployeeId());
    }
}
