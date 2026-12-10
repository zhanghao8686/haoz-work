package net.lab1024.sa.admin;

import jakarta.annotation.Resource;
import net.lab1024.sa.admin.module.system.department.dao.DepartmentDao;
import net.lab1024.sa.admin.module.system.department.domain.entity.DepartmentEntity;
import net.lab1024.sa.admin.module.system.role.dao.RoleDao;
import net.lab1024.sa.admin.module.system.role.domain.entity.RoleEntity;
import net.lab1024.sa.base.module.support.loginlog.LoginLogDao;
import net.lab1024.sa.base.module.support.loginlog.domain.LoginLogEntity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SmartAdmin 在真实 PostgreSQL 与 Redis 环境下的启动与核心读写冒烟测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
class SmartAdminPgSmokeTest {

    @Resource
    private RoleDao roleDao;

    @Resource
    private DepartmentDao departmentDao;

    @Resource
    private LoginLogDao loginLogDao;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Test
    @Transactional
    void shouldStartAndReadWritePostgresAndRedis() {
        // 1. 验证种子数据读取（smart_admin schema）
        DepartmentEntity rootDept = departmentDao.selectById(1L);
        assertNotNull(rootDept, "应能从 smart_admin.t_department 读取初始根部门");
        assertEquals("总公司", rootDept.getDepartmentName());

        RoleEntity superRole = roleDao.selectById(1L);
        assertNotNull(superRole, "应能从 smart_admin.t_role 读取超级管理员角色");
        assertEquals("super_admin", superRole.getRoleCode());

        // 2. 验证写入、自增主键回填与自动时间填充（事务结束后自动回滚）
        LoginLogEntity logEntity = new LoginLogEntity();
        logEntity.setUserId(1L);
        logEntity.setUserType(1);
        logEntity.setUserName("smoke-admin");
        logEntity.setLoginIp("127.0.0.1");
        logEntity.setLoginIpRegion("LOCAL");
        logEntity.setUserAgent("JUnit-Smoke");
        logEntity.setLoginResult(0);
        logEntity.setRemark("T2.4 PG 冒烟验证");

        int inserted = loginLogDao.insert(logEntity);
        assertEquals(1, inserted);
        assertNotNull(logEntity.getLoginLogId(), "PostgreSQL IDENTITY 自增主键应自动回填");

        LoginLogEntity loaded = loginLogDao.selectById(logEntity.getLoginLogId());
        assertNotNull(loaded);
        assertEquals("smoke-admin", loaded.getUserName());
        assertNotNull(loaded.getCreateTime(), "create_time 应已填充");

        // 3. 验证 Redis（独立 database 5）读写与清理
        String probeKey = "haoz_work:smoke:" + UUID.randomUUID();
        stringRedisTemplate.opsForValue().set(probeKey, "ok", Duration.ofSeconds(30));
        try {
            assertEquals("ok", stringRedisTemplate.opsForValue().get(probeKey));
        } finally {
            stringRedisTemplate.delete(probeKey);
        }
    }
}
