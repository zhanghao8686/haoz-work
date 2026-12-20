package net.lab1024.sa.admin.module.business.openwork.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.gateway.api.GatewayUsageFacade;
import com.haoz.openwork.gateway.module.access.domain.form.GwModelAccessRuleForm;
import com.haoz.openwork.gateway.module.access.domain.vo.GwModelAccessVO;
import com.haoz.openwork.gateway.module.access.service.GwModelAccessService;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwConnectivityTestVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwDiscoveredModelVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogFacade;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.haoz.openwork.gateway.module.route.domain.form.GwModelRouteForm;
import com.haoz.openwork.gateway.module.route.domain.vo.GwModelRouteVO;
import com.haoz.openwork.gateway.module.route.service.GwModelRouteService;
import com.haoz.openwork.gateway.module.usage.domain.form.GwResetReviewForm;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwMyUsageSummaryVO;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwResetRequestVO;
import com.haoz.openwork.gateway.module.usage.service.GwUsageMeteringService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.admin.module.business.openwork.interceptor.AdminOrgScopeInterceptor;
import net.lab1024.sa.admin.module.business.openwork.service.AdminUsageReviewService;
import net.lab1024.sa.admin.module.business.openwork.service.MasterKeyRotationService;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 企业运营后台：AI 模型网关管理接口（上游模型商脱敏托管、连通性测试、gwm_* 目录、额度策略与提额审批）。
 * 统一使用 SmartAdmin ResponseDTO 包装与 Sa-Token 权限体系。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/admin/openwork/gateway")
@Tag(name = "企业工作台-AI网关管理")
@RequiredArgsConstructor
public class AdminOpenworkGatewayController {

    private final GwCatalogFacade catalogFacade;
    private final GwQuotaGuardService quotaGuardService;
    private final GwUsageMeteringService meteringService;
    private final DenOrganizationFacade organizations;
    private final GatewayUsageFacade usage;
    private final AdminUsageReviewService review;
    private final GwModelAccessService modelAccessService;
    private final GwModelRouteService modelRouteService;
    private final MasterKeyRotationService masterKeyRotationService;

    /**
     * 将网关业务异常转为 SmartAdmin 标准 ResponseDTO 提示。
     */
    @ExceptionHandler(DenApiException.class)
    public ResponseDTO<Void> handleDenApiException(DenApiException ex) {
        return ResponseDTO.userErrorParam(ex.getMessage());
    }

    /**
     * 查询指定组织的全部上游模型商与模型目录（脱敏视图，绝不回显明文或密文 API Key）。
     */
    @Operation(summary = "查询上游模型商与目录列表")
    @GetMapping("/org/{orgId}/providers")
    @SaCheckPermission("openwork:gateway:query")
    public ResponseDTO<List<GwUpstreamProviderVO>> listProviders(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(catalogFacade.listOrgProviders(orgId, false));
    }

    /**
     * 为指定组织新增上游大模型提供商（API Key 强制 AES-256-GCM 加密存储）。
     */
    @Operation(summary = "新增上游大模型提供商")
    @PostMapping("/org/{orgId}/providers/create")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<GwUpstreamProviderVO> createProvider(
            @PathVariable("orgId") String orgId,
            @RequestBody GwProviderCreateForm form) {
        return ResponseDTO.ok(catalogFacade.createProvider(orgId, form));
    }

    /**
     * 一键测试上游大模型提供商的网络与密钥连通性。
     */
    @Operation(summary = "测试上游提供商连通性")
    @PostMapping("/org/{orgId}/providers/{providerId}/test")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<GwConnectivityTestVO> testProviderConnectivity(
            @PathVariable("orgId") String orgId,
            @PathVariable("providerId") String providerId) {
        return ResponseDTO.ok(catalogFacade.testProviderConnectivity(orgId, providerId));
    }

    /**
     * 从上游大模型提供商自动拉取可用模型列表（供管理员勾选批量导入）。
     */
    @Operation(summary = "拉取上游可用模型列表")
    @PostMapping("/org/{orgId}/providers/{providerId}/discover-models")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<List<GwDiscoveredModelVO>> discoverUpstreamModels(
            @PathVariable("orgId") String orgId,
            @PathVariable("providerId") String providerId) {
        return ResponseDTO.ok(catalogFacade.discoverUpstreamModels(orgId, providerId));
    }

    /**
     * 批量将勾选的上游模型导入组织模型目录（已存在的别名自动跳过）。
     */
    @Operation(summary = "批量导入上游模型到目录")
    @PostMapping("/org/{orgId}/providers/{providerId}/models/batch-add")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<List<GwModelCatalogVO>> batchAddModels(
            @PathVariable("orgId") String orgId,
            @PathVariable("providerId") String providerId,
            @RequestBody List<GwModelCatalogForm> models) {
        return ResponseDTO.ok(catalogFacade.batchAddModels(orgId, providerId, models));
    }

    /**
     * 为指定组织添加可用模型目录项（gwm_* 别名映射与 Token 单价）。
     */
    @Operation(summary = "添加组织模型目录项")
    @PostMapping("/org/{orgId}/models/add")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<GwModelCatalogVO> addModel(
            @PathVariable("orgId") String orgId,
            @RequestBody GwModelCatalogForm form) {
        return ResponseDTO.ok(catalogFacade.addModel(orgId, form));
    }

    /**
     * 查询指定组织当前生效的默认额度策略（用于后台配置表单真实回显）。
     */
    @Operation(summary = "查询组织默认额度策略")
    @GetMapping("/org/{orgId}/quota/org-default")
    @SaCheckPermission("openwork:usage:query")
    public ResponseDTO<Object> getOrgDefaultQuota(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(quotaGuardService.findEffectivePolicy(orgId, null));
    }

    /**
     * 配置组织级默认日/月 Token、费用上限与 RPM 限流策略。
     */
    @Operation(summary = "配置组织默认额度策略")
    @PostMapping("/org/{orgId}/quota/org-default")
    @SaCheckPermission("openwork:quota:manage")
    public ResponseDTO<String> saveOrgDefaultQuota(
            @PathVariable("orgId") String orgId,
            @RequestBody GwQuotaPolicyForm form) {
        quotaGuardService.upsertPolicy(orgId, "org_default", null, form);
        return ResponseDTO.ok();
    }

    /**
     * 配置成员专属日/月额度与 RPM 限流策略（优先级高于组织默认策略）。
     */
    @Operation(summary = "配置成员专属额度策略")
    @PostMapping("/org/{orgId}/quota/member/{userId}")
    @SaCheckPermission("openwork:quota:manage")
    public ResponseDTO<String> saveMemberQuota(
            @PathVariable("orgId") String orgId,
            @PathVariable("userId") String userId,
            @RequestBody GwQuotaPolicyForm form) {
        quotaGuardService.upsertPolicy(orgId, "member", userId, form);
        return ResponseDTO.ok();
    }

    /** 用量查询者无需获得成员目录权限。 */
    @GetMapping("/usage/context")
    @SaCheckPermission("openwork:usage:query")
    public ResponseDTO<Map<String, Object>> usageContext(
            @RequestAttribute(AdminOrgScopeInterceptor.USAGE_REVIEW) boolean reviewAllowed,
            @RequestAttribute(AdminOrgScopeInterceptor.QUOTA_MANAGE) boolean manage,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory) {
        String bound = AdminOrgScopeInterceptor.resolveCurrentBoundOrgId();
        var available = organizations.listOrganizations(null).stream()
                .filter(org -> (bound == null || bound.equals(org.getId())) && "active".equals(org.getStatus()))
                .map(org -> Map.of("id", org.getId(), "name", org.getName(), "slug", org.getSlug())).toList();
        return ResponseDTO.ok(Map.of("organizations", available, "review", reviewAllowed,
                "manage", manage, "directory", directory));
    }

    /** 查询指定组织已结算用量和最近调用尝试（默认 7 天）。 */
    @Operation(summary = "查询组织 Token 用量汇总")
    @GetMapping("/org/{orgId}/usage/summary")
    @SaCheckPermission("openwork:usage:query")
    public ResponseDTO<GwMyUsageSummaryVO> getOrgUsageSummary(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "days", defaultValue = "7") int days,
            @RequestParam(required = false) String turnId, @RequestParam(required = false) String requestId,
            @RequestParam(required = false) String usagePurpose, @RequestParam(required = false) String attemptState,
            @RequestAttribute(AdminOrgScopeInterceptor.USAGE_REVIEW) boolean reviewAllowed) {
        var result = usage.attempts(orgId, days, new GatewayUsageFacade.Filter(turnId, requestId, usagePurpose, attemptState));
        result.setCanReconcile(reviewAllowed && review.allowed(orgId, SmartRequestUtil.getRequestUserId()));
        return ResponseDTO.ok(result);
    }

    /** 组织、查询和审批权限由实际角色核对，服务层再次校验核对资格。 */
    @PostMapping("/org/{orgId}/usage/{requestId}/reconcile")
    @SaCheckPermission({"openwork:usage:query", "openwork:usage:review"})
    public ResponseDTO<GatewayUsageFacade.Outcome> reconcile(
            @PathVariable("orgId") String orgId, @PathVariable("requestId") String requestId,
            @RequestBody GatewayUsageFacade.Receipt receipt) {
        return ResponseDTO.ok(review.reconcile(orgId, requestId, SmartRequestUtil.getRequestUserId(), receipt));
    }

    /**
     * 查询指定组织的员工提额/重置申请列表（可按 pending/approved/rejected 筛选）。
     */
    @Operation(summary = "查询员工提额申请列表")
    @GetMapping("/org/{orgId}/reset-requests")
    @SaCheckPermission("openwork:usage:query")
    public ResponseDTO<List<GwResetRequestVO>> listResetRequests(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "status", required = false) String status) {
        return ResponseDTO.ok(meteringService.listOrgResetRequests(orgId, status));
    }

    /**
     * 管理员审批员工提额/重置申请（审批通过后立即清零周期计数并按需提高限额）。
     */
    @Operation(summary = "审批员工提额申请")
    @PostMapping("/org/{orgId}/reset-requests/{requestId}/review")
    @SaCheckPermission("openwork:usage:review")
    public ResponseDTO<GwResetRequestVO> reviewResetRequest(
            @PathVariable("orgId") String orgId,
            @PathVariable("requestId") String requestId,
            @RequestBody(required = false) GwResetReviewForm form) {
        Long adminId = SmartRequestUtil.getRequestUserId();
        String reviewer = adminId != null ? "admin:" + adminId : "admin";
        return ResponseDTO.ok(meteringService.reviewResetRequest(orgId, requestId, reviewer, form));
    }

    /**
     * 查询指定模型的细粒度可见与调用权限规则列表。
     */
    @Operation(summary = "查询模型访问权限规则")
    @GetMapping("/org/{orgId}/models/{modelId}/access")
    @SaCheckPermission("openwork:gateway:query")
    public ResponseDTO<List<GwModelAccessVO>> listModelAccess(
            @PathVariable("orgId") String orgId,
            @PathVariable("modelId") String modelId) {
        return ResponseDTO.ok(modelAccessService.listRules(orgId, modelId));
    }

    /**
     * 覆盖保存指定模型的细粒度访问权限规则（传空列表代表恢复全组织开放）。
     */
    @Operation(summary = "保存模型访问权限规则")
    @PostMapping("/org/{orgId}/models/{modelId}/access")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<List<GwModelAccessVO>> replaceModelAccess(
            @PathVariable("orgId") String orgId,
            @PathVariable("modelId") String modelId,
            @RequestBody List<GwModelAccessRuleForm> rules) {
        return ResponseDTO.ok(modelAccessService.replaceRules(orgId, modelId, rules));
    }

    /**
     * 查询指定模型别名的多上游主备 Fallback 路由列表。
     */
    @Operation(summary = "查询模型主备降级路由")
    @GetMapping("/org/{orgId}/routes")
    @SaCheckPermission("openwork:gateway:query")
    public ResponseDTO<List<GwModelRouteVO>> listModelRoutes(
            @PathVariable("orgId") String orgId,
            @RequestParam("gatewayModelAlias") String gatewayModelAlias) {
        return ResponseDTO.ok(modelRouteService.listRoutes(orgId, gatewayModelAlias));
    }

    /**
     * 覆盖保存指定模型别名的多上游主备 Fallback 路由列表。
     */
    @Operation(summary = "保存模型主备降级路由")
    @PostMapping("/org/{orgId}/routes")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<List<GwModelRouteVO>> replaceModelRoutes(
            @PathVariable("orgId") String orgId,
            @RequestParam("gatewayModelAlias") String gatewayModelAlias,
            @RequestBody List<GwModelRouteForm> routes) {
        return ResponseDTO.ok(modelRouteService.replaceRoutes(orgId, gatewayModelAlias, routes));
    }

    /**
     * 在线触发全库加密凭据的主密钥轮换（将 Den 与 Gateway 旧版密文重加密为当前最新版本）。
     */
    @Operation(summary = "在线轮换主密钥")
    @PostMapping("/ops/rotate-master-key")
    @SaCheckPermission("openwork:gateway:manage")
    public ResponseDTO<MasterKeyRotationService.RotationResultVO> rotateMasterKey() {
        return ResponseDTO.ok(masterKeyRotationService.rotateAllEncryptedSecrets());
    }
}
