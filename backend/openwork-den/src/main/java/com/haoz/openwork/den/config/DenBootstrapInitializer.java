package com.haoz.openwork.den.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Map;

/**
 * 控制面初始组织与管理员账号环境变量引导器（幂等执行，仅在配置环境变量时生效，不写死任何密码）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DenBootstrapInitializer implements ApplicationRunner {

    private final Environment environment;
    private final DenOrganizationDao organizationDao;
    private final DenOrganizationService organizationService;
    private final DenDesktopPolicyService policyService;

    @Override
    public void run(ApplicationArguments args) {
        String slug = environment.getProperty("OPENWORK_BOOTSTRAP_ORG_SLUG");
        String ownerEmail = environment.getProperty("OPENWORK_BOOTSTRAP_OWNER_EMAIL");
        String ownerPassword = environment.getProperty("OPENWORK_BOOTSTRAP_OWNER_PASSWORD");
        if (!StringUtils.hasText(slug) || !StringUtils.hasText(ownerEmail) || !StringUtils.hasText(ownerPassword)) {
            return;
        }
        String normalizedSlug = slug.trim().toLowerCase(Locale.ROOT);
        DenOrganizationEntity existing = organizationDao.selectOne(
                new LambdaQueryWrapper<DenOrganizationEntity>().eq(DenOrganizationEntity::getSlug, normalizedSlug));
        if (existing != null) {
            return;
        }

        String orgName = environment.getProperty("OPENWORK_BOOTSTRAP_ORG_NAME", "Haoz Work Demo");
        String ownerName = environment.getProperty("OPENWORK_BOOTSTRAP_OWNER_NAME", "Org Admin");
        DenOrganizationEntity created = organizationService.createOrganization(
                normalizedSlug, orgName, 50, ownerEmail.trim(), ownerName, ownerPassword, 1L);
        policyService.publishPolicy(created.getId(), false, false, Map.of("brandAppName", orgName), "bootstrap");
        log.info("已按环境变量自动初始化初始控制面组织 slug={} id={}", normalizedSlug, created.getId());
    }
}
