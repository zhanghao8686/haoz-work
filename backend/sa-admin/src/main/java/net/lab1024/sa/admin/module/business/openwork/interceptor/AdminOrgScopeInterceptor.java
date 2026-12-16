package net.lab1024.sa.admin.module.business.openwork.interceptor;

import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.admin.module.system.login.domain.RequestEmployee;
import net.lab1024.sa.base.common.domain.RequestUser;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import net.lab1024.sa.base.common.util.SmartResponseUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

/**
 * 企业运营后台多租户组织范围隔离拦截器（方案 B：1 字段 + 1 拦截器）。
 * <p>
 * 当后台管理员账号的 {@code bound_org_id} 为空时视为平台超管全放行；
 * 当 {@code bound_org_id} 非空时视为企业租户管理员：
 * 1. 强制校验所绑定的组织仍处于 active 状态；
 * 2. 禁止调用平台级操作（如创建新组织、轮换全库主密钥）；
 * 3. 强制校验路径参数 {@code {orgId}} 与 {@code bound_org_id} 一致，严防跨租户越权。
 *
 * @author haoz
 * @date 2026-12-16
 */
@Component
@RequiredArgsConstructor
public class AdminOrgScopeInterceptor implements HandlerInterceptor {

    private final DenOrganizationDao organizationDao;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String boundOrgId = resolveCurrentBoundOrgId();
        if (!StringUtils.hasText(boundOrgId)) {
            return true;
        }

        // 1. 校验绑定组织仍存在且处于启用状态（停用组织自动阻断其租户管理员操作）
        DenOrganizationEntity org = organizationDao.selectById(boundOrgId);
        if (org == null || !"active".equalsIgnoreCase(org.getStatus())) {
            SmartResponseUtil.write(response, ResponseDTO.userErrorParam("当前绑定的企业组织已停用或不存在，请联系平台管理员"));
            return false;
        }

        // 2. 拦截仅限平台超管操作的路径
        String uri = request.getRequestURI();
        if (uri != null && (uri.startsWith("/admin/openwork/den/org/create")
                || uri.startsWith("/admin/openwork/gateway/ops/"))) {
            SmartResponseUtil.write(response, ResponseDTO.userErrorParam("企业租户管理员无权执行平台级运维操作"));
            return false;
        }

        // 3. 强制校验路径变量 {orgId} 必须等于 boundOrgId
        Object attr = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (attr instanceof Map<?, ?> pathVars) {
            Object rawOrgId = pathVars.get("orgId");
            if (rawOrgId != null && !boundOrgId.equals(String.valueOf(rawOrgId))) {
                SmartResponseUtil.write(response, ResponseDTO.userErrorParam("无权跨组织访问其他企业的数据"));
                return false;
            }
        }
        return true;
    }

    /**
     * 获取当前登录后台管理员绑定的租户组织 ID（平台超管返回 null）。
     */
    public static String resolveCurrentBoundOrgId() {
        RequestUser user = SmartRequestUtil.getRequestUser();
        if (user instanceof RequestEmployee emp && StringUtils.hasText(emp.getBoundOrgId())) {
            return emp.getBoundOrgId().trim();
        }
        return null;
    }
}
