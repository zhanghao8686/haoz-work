package net.lab1024.sa.admin.module.business.openwork.interceptor;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.admin.module.system.login.domain.RequestEmployee;
import net.lab1024.sa.admin.module.system.role.domain.vo.RoleVO;
import net.lab1024.sa.admin.module.system.role.service.RoleEmployeeService;
import net.lab1024.sa.admin.module.system.role.service.RoleMenuService;
import net.lab1024.sa.base.common.domain.RequestUser;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import net.lab1024.sa.base.common.util.SmartResponseUtil;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 企业运营后台多租户组织范围隔离拦截器（方案 B：1 字段 + 1 拦截器）。
 * <p>
 * 未绑定组织的账号必须具备平台角色，知识内容操作还要验证实际角色授权；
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

    public static final String RESOURCE_MANAGE = "openwork.resourceManage";
    public static final String DIRECTORY_ACCESS = "openwork.directoryAccess";
    public static final String KNOWLEDGE_MANAGE = "openwork.knowledgeManage";
    public static final String PROVIDER_ACCESS = "openwork.providerAccess";
    public static final String USAGE_REVIEW = "openwork.usageReview";
    public static final String USAGE_ACCESS = "openwork.usageAccess";
    public static final String QUOTA_MANAGE = "openwork.quotaManage";
    private final DenOrganizationFacade organizations;
    private final RoleEmployeeService roleEmployees;
    private final RoleMenuService roleMenus;
    private final org.mybatis.spring.SqlSessionTemplate sqlSession;

    /** 校验租户边界和目标操作权限，不能使用管理员标记绕过企业内容授权。 */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String boundOrgId = resolveCurrentBoundOrgId();
        Object attr = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String orgId = attr instanceof Map<?, ?> vars && vars.get("orgId") instanceof String id ? id : boundOrgId;
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        boolean bound = StringUtils.hasText(boundOrgId);
        if (!(SmartRequestUtil.getRequestUser() instanceof RequestEmployee employee)
                || employee.getEmployeeId() == null || (bound && !boundOrgId.equals(orgId))) {
            SmartResponseUtil.write(response, ResponseDTO.userErrorParam("无权跨组织访问其他企业的数据"));
            return false;
        }
        boolean usageContext = route.equals("/admin/openwork/gateway/usage/context");
        boolean auditContext = route.equals("/admin/openwork/den/audit-logs/context");
        boolean audit = auditContext || route.startsWith("/admin/openwork/den/org/{orgId}/audit-logs");
        boolean resourceContext = route.equals("/admin/openwork/den/resources/context");
        boolean context = route.equals("/admin/openwork/den/kbs/context") || resourceContext || usageContext || auditContext;
        boolean usage = usageContext || route.startsWith("/admin/openwork/gateway/org/{orgId}/usage/");
        boolean bi = route.startsWith("/admin/openwork/den/org/{orgId}/bi/");
        boolean knowledge = context || bi
                || route.matches("/admin/openwork/den/org/\\{orgId}/(kbs|kb-graph|kb-metrics|resources)(/.*)?")
                || route.equals("/admin/openwork/den/org/{orgId}/members");
        if (!bound || knowledge || usage || audit) {
            // 即使在同一事务内重新鉴权，也不能沿用上一次判断的角色和菜单。
            sqlSession.clearCache();
            var roles = roleEmployees.getRoleIdList(employee.getEmployeeId());
            if (!bound && roles.stream().noneMatch(role -> "super_admin".equals(role.getRoleCode()))) {
                SmartResponseUtil.write(response, ResponseDTO.userErrorParam("此操作需要平台角色"));
                return false;
            }
            if ((knowledge || usage || audit) && ((!context && !organizations.isActiveOrganization(orgId))
                    || !hasExplicitPermission(request, handler, roles.stream().map(RoleVO::getRoleId).toList()))) {
                SmartResponseUtil.write(response, ResponseDTO.userErrorParam(audit ? "无权访问该组织的审计记录"
                        : usage ? "无权访问该组织的用量" : "无权访问该组织的知识资料"));
                return false;
            }
            // 超管的菜单权限不能替代受管组织的问数准入，历史和手工重跑也走同一限制。
            if (bi && organizations.managedWork(orgId) != DenOrganizationFacade.ManagedWork.LEGACY) {
                SmartResponseUtil.write(response, ResponseDTO.userErrorParam("当前组织未开放此功能"));
                return false;
            }
        }
        if (!bound) {
            return true;
        }

        // 1. 校验绑定组织仍存在且处于启用状态（停用组织自动阻断其租户管理员操作）
        if (!organizations.isActiveOrganization(boundOrgId)) {
            SmartResponseUtil.write(response, ResponseDTO.userErrorParam("当前绑定的企业组织已停用或不存在，请联系平台管理员"));
            return false;
        }

        // 2. 拦截仅限平台超管操作的路径
        String uri = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) == null
                ? request.getRequestURI() : route;
        if (uri != null && (uri.startsWith("/admin/openwork/den/org/create")
                || uri.startsWith("/admin/openwork/gateway/ops/"))) {
            SmartResponseUtil.write(response, ResponseDTO.userErrorParam("企业租户管理员无权执行平台级运维操作"));
            return false;
        }

        return true;
    }

    /** 始终按实际角色查菜单，避免 SmartAdmin 的超级管理员全菜单投影被当作内容授权。 */
    private boolean hasExplicitPermission(HttpServletRequest request, Object handler, List<Long> roleIds) {
        if (!(handler instanceof HandlerMethod method)) {
            return false;
        }
        var required = method.getMethodAnnotation(SaCheckPermission.class);
        if (required == null || required.value().length == 0) {
            return false;
        }
        var permissions = roleMenus.getMenuList(roleIds, false).stream()
                .filter(menu -> !Boolean.TRUE.equals(menu.getDisabledFlag()) && StringUtils.hasText(menu.getApiPerms()))
                .flatMap(menu -> Arrays.stream(menu.getApiPerms().split(",")))
                .map(String::trim).collect(Collectors.toSet());
        boolean manage = permissions.contains("openwork:kb:manage");
        request.setAttribute(USAGE_REVIEW, permissions.contains("openwork:usage:review"));
        request.setAttribute(USAGE_ACCESS, permissions.contains("openwork:usage:query"));
        request.setAttribute(QUOTA_MANAGE, permissions.contains("openwork:quota:manage"));
        request.setAttribute(KNOWLEDGE_MANAGE, manage);
        boolean resourceManager = permissions.contains("openwork:resource:save");
        request.setAttribute(RESOURCE_MANAGE,resourceManager);
        boolean usage = "/admin/openwork/gateway/usage/context".equals(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        boolean resource = route.contains("/resources");
        request.setAttribute(DIRECTORY_ACCESS, (manage || usage || resource && resourceManager)
                && permissions.contains("openwork:org:query"));
        request.setAttribute(PROVIDER_ACCESS, manage && permissions.contains("openwork:gateway:query"));
        // 两个预览和回执入口复用路径，控制器还会按实际对象验证对应管理权。
        if (required.mode() == cn.dev33.satoken.annotation.SaMode.OR) {
            return Arrays.stream(required.value()).anyMatch(permissions::contains);
        }
        return permissions.containsAll(Arrays.asList(required.value()));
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
