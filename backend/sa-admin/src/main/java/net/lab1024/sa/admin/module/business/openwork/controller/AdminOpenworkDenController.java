package net.lab1024.sa.admin.module.business.openwork.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.haoz.openwork.den.module.resource.service.WorkResourceManagementService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenKnowledgeFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.kb.service.KbTurnAuditService;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpConnectionSaveForm;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpCredentialSaveForm;
import com.haoz.openwork.den.module.mcp.domain.form.DenMcpDiscoverForm;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpCheckVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpDiscoverVO;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpPresetVO;
import com.haoz.openwork.den.module.mcp.service.DenMcpConnectionService;
import com.haoz.openwork.den.module.mcp.service.DenMcpCredentialService;
import com.haoz.openwork.den.module.approval.domain.form.DenToolApprovalDecisionForm;
import com.haoz.openwork.den.module.approval.domain.vo.DenToolApprovalVO;
import com.haoz.openwork.den.module.approval.service.DenToolApprovalService;
import com.haoz.openwork.den.module.sso.domain.form.DenSsoProviderSaveForm;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoProviderVO;
import com.haoz.openwork.den.module.sso.service.DenSsoService;
import com.haoz.openwork.den.module.plugin.domain.form.DenMarketplaceSaveForm;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginAccessGrantForm;
import com.haoz.openwork.den.module.plugin.domain.form.DenPluginSaveForm;
import com.haoz.openwork.den.module.plugin.domain.vo.DenMarketplaceVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginAccessVO;
import com.haoz.openwork.den.module.plugin.domain.vo.DenPluginVO;
import com.haoz.openwork.den.module.plugin.service.DenPluginService;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.policy.domain.entity.DenDesktopPolicyEntity;
import com.haoz.openwork.den.module.policy.domain.form.DenPublishPolicyForm;
import com.haoz.openwork.den.module.policy.domain.vo.DenDesktopPolicyVersionVO;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import com.haoz.openwork.den.module.resource.service.DenResourceReceiptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import net.lab1024.sa.admin.module.business.openwork.domain.form.AdminMemberActionForm;
import net.lab1024.sa.admin.module.business.openwork.domain.form.AdminMemberInviteForm;
import net.lab1024.sa.admin.module.business.openwork.domain.form.AdminOrgCreateForm;
import net.lab1024.sa.admin.module.business.openwork.domain.form.AdminOrgUpdateForm;
import net.lab1024.sa.admin.module.business.openwork.domain.vo.AdminAuditLogVO;
import net.lab1024.sa.admin.module.business.openwork.domain.vo.AdminInviteResultVO;
import net.lab1024.sa.admin.module.business.openwork.domain.vo.AdminMemberVO;
import net.lab1024.sa.admin.module.business.openwork.domain.vo.AdminOrgVO;
import net.lab1024.sa.admin.module.business.openwork.interceptor.AdminOrgScopeInterceptor;
import net.lab1024.sa.base.common.code.UserErrorCode;
import net.lab1024.sa.base.common.domain.ResponseDTO;
import net.lab1024.sa.base.common.util.SmartRequestUtil;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 企业运营后台：控制面管理接口（组织/成员、桌面安全策略、受管资源与审计日志）。
 * 统一使用 SmartAdmin ResponseDTO 包装与 Sa-Token 权限体系，通过 Facade/Service 调用 openwork-den。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/admin/openwork/den")
@Tag(name = "企业工作台-控制面管理")
@RequiredArgsConstructor
public class AdminOpenworkDenController {

    private final DenOrganizationFacade organizationFacade;
    private final DenKnowledgeFacade knowledge;
    private final DenDesktopPolicyService desktopPolicyService;
    private final WorkResourceManagementService managedResources;
    private final DenResourceReceiptService receipts;
    private final DenAuditLogService auditLogService;
    private final KbTurnAuditService turnAudit;
    private final DenMcpConnectionService mcpConnectionService;
    private final DenMcpCredentialService mcpCredentialService;
    private final DenPluginService pluginService;
    private final DenSsoService ssoService;
    private final DenToolApprovalService toolApprovalService;

    /**
     * 将控制面业务异常转换为 SmartAdmin 标准 ResponseDTO 错误提示，方便 admin-web 统一弹窗展示。
     */
    @ExceptionHandler(DenApiException.class)
    public ResponseDTO<Void> handleDenApiException(DenApiException ex) {
        if ("resource_revision_conflict".equals(ex.getCode())) {
            return ResponseDTO.error(UserErrorCode.RESOURCE_REVISION_CONFLICT);
        }
        if ("revision_conflict".equals(ex.getCode())) {
            return ResponseDTO.error(UserErrorCode.KNOWLEDGE_REVISION_CONFLICT);
        }
        return ResponseDTO.userErrorParam(ex.getMessage());
    }

    /** 知识库页面不依赖组织管理菜单，单独返回可选组织及实际角色权限。 */
    @GetMapping("/kbs/context")
    @SaCheckPermission("openwork:kb:query")
    public ResponseDTO<Map<String, Object>> knowledgeContext(
            @RequestAttribute(AdminOrgScopeInterceptor.KNOWLEDGE_MANAGE) boolean manage,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory,
            @RequestAttribute(AdminOrgScopeInterceptor.PROVIDER_ACCESS) boolean providers) {
        String bound = AdminOrgScopeInterceptor.resolveCurrentBoundOrgId();
        var available = organizationFacade.listOrganizations(null).stream()
                .filter(org -> (bound == null || bound.equals(org.getId())) && "active".equals(org.getStatus()))
                .map(org -> Map.of("id", org.getId(), "name", org.getName(), "slug", org.getSlug()))
                .toList();
        return ResponseDTO.ok(Map.of("organizations", available, "manage", manage,
                "directory", directory, "providers", providers));
    }

    /** 资源查询不附赠组织目录及编辑权限。 */
    @Operation(summary = "查询资源管理可用组织与权限")
    @GetMapping("/resources/context")
    @SaCheckPermission("openwork:resource:query")
    public ResponseDTO<Map<String,Object>> resourceContext(
            @RequestAttribute(AdminOrgScopeInterceptor.RESOURCE_MANAGE) boolean manage,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory) {
        String bound = AdminOrgScopeInterceptor.resolveCurrentBoundOrgId();
        var available = organizationFacade.listOrganizations(null).stream()
                .filter(org -> (bound == null || bound.equals(org.getId())) && "active".equals(org.getStatus()))
                .map(org -> Map.of("id",org.getId(),"name",org.getName(),"slug",org.getSlug())).toList();
        return ResponseDTO.ok(Map.of("organizations",available,"manage",manage,"directory",manage && directory));
    }

    /** 按对象分配管理权限，知识管理不能代替资源管理。 */
    @Operation(summary = "预览内容或授权变更影响")
    @PostMapping("/org/{orgId}/resources/preview")
    @SaCheckPermission(value={"openwork:kb:manage","openwork:resource:save"}, mode=SaMode.OR)
    public ResponseDTO<Map<String,Object>> previewAccess(
            @PathVariable("orgId") String orgId, @RequestBody Map<String,Object> body,
            @RequestAttribute(AdminOrgScopeInterceptor.KNOWLEDGE_MANAGE) boolean kb,
            @RequestAttribute(AdminOrgScopeInterceptor.RESOURCE_MANAGE) boolean resources,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory) {
        if ("kb".equals(body.get("kind"))) {
            if (!kb || !directory && (body.containsKey("userIds") || body.containsKey("memberIds"))) {
                return ResponseDTO.error(UserErrorCode.NO_PERMISSION);
            }
            return ResponseDTO.ok(knowledge.previewAccess(orgId,body));
        }
        if (!resources) return ResponseDTO.error(UserErrorCode.NO_PERMISSION);
        return ResponseDTO.ok(managedResources.preview(orgId,body,directory));
    }

    /** 查看终端状态必须同时具备对象管理权及目录权限。 */
    @Operation(summary = "分页查询授权及登录终端应用结果")
    @GetMapping("/org/{orgId}/resources/effective-access")
    @SaCheckPermission(value={"openwork:kb:manage","openwork:resource:save"}, mode=SaMode.OR)
    public ResponseDTO<DenResourceReceiptService.Access> effectiveAccess(
            @PathVariable("orgId") String orgId, @RequestParam("kind") String kind, @RequestParam("id") String id,
            @RequestParam(value="userId", required=false) String userId,
            @RequestParam(value="pageNum", defaultValue="1") int page,
            @RequestParam(value="pageSize", defaultValue="20") int size,
            @RequestAttribute(AdminOrgScopeInterceptor.KNOWLEDGE_MANAGE) boolean kb,
            @RequestAttribute(AdminOrgScopeInterceptor.RESOURCE_MANAGE) boolean resources,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory) {
        if (!directory || !("kb".equals(kind) ? kb : resources)) return ResponseDTO.error(UserErrorCode.NO_PERMISSION);
        return ResponseDTO.ok(receipts.effectiveAccess(orgId,kind,id,userId,page,size));
    }

    /**
     * 查询全部企业组织列表（支持按名称或 slug 关键字筛选）。
     */
    @Operation(summary = "查询企业组织列表")
    @GetMapping("/org/list")
    @SaCheckPermission("openwork:org:query")
    public ResponseDTO<List<AdminOrgVO>> listOrganizations(@RequestParam(value = "keyword", required = false) String keyword) {
        String boundOrgId = AdminOrgScopeInterceptor.resolveCurrentBoundOrgId();
        List<AdminOrgVO> list = organizationFacade.listOrganizations(keyword).stream()
                .filter(org -> boundOrgId == null || boundOrgId.equals(org.getId()))
                .map(this::toOrgVO)
                .toList();
        return ResponseDTO.ok(list);
    }

    /**
     * 新建企业组织并创建首位组织所有者账号。
     */
    @Operation(summary = "新建企业组织")
    @PostMapping("/org/create")
    @SaCheckPermission("openwork:org:add")
    public ResponseDTO<AdminOrgVO> createOrganization(@Valid @RequestBody AdminOrgCreateForm form) {
        if (AdminOrgScopeInterceptor.resolveCurrentBoundOrgId() != null) {
            return ResponseDTO.userErrorParam("企业租户管理员无权新建组织");
        }
        Long adminId = SmartRequestUtil.getRequestUserId();
        DenOrganizationEntity created = organizationFacade.createOrganization(
                form.getSlug(), form.getName(), form.getSeatLimit(),
                form.getOwnerEmail(), form.getOwnerDisplayName(), form.getOwnerPassword(), adminId);
        return ResponseDTO.ok(toOrgVO(created));
    }

    /**
     * 修改组织名称、状态（启用/停用/归档）或最大席位数。
     */
    @Operation(summary = "修改企业组织信息")
    @PostMapping("/org/update")
    @SaCheckPermission("openwork:org:update")
    public ResponseDTO<AdminOrgVO> updateOrganization(@Valid @RequestBody AdminOrgUpdateForm form) {
        String boundOrgId = AdminOrgScopeInterceptor.resolveCurrentBoundOrgId();
        if (boundOrgId != null && !boundOrgId.equals(form.getOrganizationId())) {
            return ResponseDTO.userErrorParam("无权修改其他企业组织的信息");
        }
        DenOrganizationEntity updated = organizationFacade.updateOrganization(
                form.getOrganizationId(), form.getName(), form.getStatus(), form.getSeatLimit());
        return ResponseDTO.ok(toOrgVO(updated));
    }

    /**
     * 查询指定组织下的全部成员列表。
     */
    @Operation(summary = "查询组织成员列表")
    @GetMapping("/org/{orgId}/members")
    @SaCheckPermission("openwork:org:query")
    public ResponseDTO<List<AdminMemberVO>> listMembers(@PathVariable("orgId") String orgId) {
        List<AdminMemberVO> list = organizationFacade.listOrganizationMembers(orgId).stream()
                .map(m -> AdminMemberVO.builder()
                        .memberId(m.memberId())
                        .userId(m.userId())
                        .email(m.email())
                        .displayName(m.displayName())
                        .role(m.role())
                        .status(m.status())
                        .joinedAt(m.joinedAt())
                        .revokedAt(m.revokedAt())
                        .build())
                .toList();
        return ResponseDTO.ok(list);
    }

    /**
     * 邀请新员工加入组织，返回一次性激活链接（/invite?token=...）。
     */
    @Operation(summary = "邀请成员并生成激活链接")
    @PostMapping("/org/{orgId}/members/invite")
    @SaCheckPermission("openwork:member:invite")
    public ResponseDTO<AdminInviteResultVO> inviteMember(
            @PathVariable("orgId") String orgId,
            @Valid @RequestBody AdminMemberInviteForm form) {
        String actor = currentAdminActor();
        String token = organizationFacade.inviteMember(orgId, form.getEmail(), form.getRole(), actor);
        return ResponseDTO.ok(AdminInviteResultVO.builder()
                .inviteToken(token)
                .inviteUrl("/invite?token=" + token)
                .build());
    }

    /**
     * 修改指定组织成员的角色（owner / admin / member）。
     */
    @Operation(summary = "修改成员角色")
    @PostMapping("/org/{orgId}/members/role")
    @SaCheckPermission("openwork:member:update")
    public ResponseDTO<String> updateMemberRole(
            @PathVariable("orgId") String orgId,
            @Valid @RequestBody AdminMemberActionForm form) {
        organizationFacade.updateMemberRole(orgId, form.getUserId(), form.getRole());
        return ResponseDTO.ok();
    }

    /**
     * 管理员重置指定成员的登录密码。
     */
    @Operation(summary = "重置成员密码")
    @PostMapping("/org/{orgId}/members/reset-password")
    @SaCheckPermission("openwork:member:update")
    public ResponseDTO<String> resetMemberPassword(
            @PathVariable("orgId") String orgId,
            @Valid @RequestBody AdminMemberActionForm form) {
        organizationFacade.resetMemberPassword(orgId, form.getUserId(), form.getNewPassword());
        return ResponseDTO.ok();
    }

    /**
     * 一键撤销成员资格，同时自动吊销其名下全部 AI 网关密钥并清理缓存。
     */
    @Operation(summary = "撤销成员资格")
    @PostMapping("/org/{orgId}/members/revoke")
    @SaCheckPermission("openwork:member:revoke")
    public ResponseDTO<String> revokeMember(
            @PathVariable("orgId") String orgId,
            @Valid @RequestBody AdminMemberActionForm form) {
        organizationFacade.revokeMember(orgId, form.getUserId());
        return ResponseDTO.ok();
    }

    /**
     * 查询指定组织的桌面安全策略版本历史。
     */
    @Operation(summary = "查询桌面安全策略版本历史")
    @GetMapping("/org/{orgId}/policy/versions")
    @SaCheckPermission("openwork:policy:query")
    public ResponseDTO<List<DenDesktopPolicyVersionVO>> listPolicyVersions(@PathVariable("orgId") String orgId) {
        List<DenDesktopPolicyVersionVO> list = desktopPolicyService.listVersions(orgId).stream()
                .map(p -> DenDesktopPolicyVersionVO.builder()
                        .id(p.getId())
                        .organizationId(p.getOrganizationId())
                        .version(p.getVersion())
                        .active(p.getActiveFlag())
                        .sandboxOnly(p.getSandboxOnlyFlag())
                        .allowLocalProviderKeys(p.getAllowLocalProviderKeysFlag())
                        .publishedAt(p.getPublishedAt())
                        .build())
                .toList();
        return ResponseDTO.ok(list);
    }

    /**
     * 为指定组织发布新版本桌面安全策略（自动失活旧版本并写审计日志）。
     */
    @Operation(summary = "发布新版本桌面安全策略")
    @PostMapping("/org/{orgId}/policy/publish")
    @SaCheckPermission("openwork:policy:publish")
    public ResponseDTO<DenDesktopPolicyVersionVO> publishPolicy(
            @PathVariable("orgId") String orgId,
            @RequestBody DenPublishPolicyForm form) {
        DenDesktopPolicyEntity published = desktopPolicyService.publishPolicy(
                orgId,
                Boolean.TRUE.equals(form.getSandboxOnly()),
                Boolean.TRUE.equals(form.getAllowLocalProviderKeys()),
                form.getPolicy() != null ? form.getPolicy() : Map.of(),
                currentAdminActor());
        return ResponseDTO.ok(DenDesktopPolicyVersionVO.builder()
                .id(published.getId())
                .organizationId(published.getOrganizationId())
                .version(published.getVersion())
                .active(published.getActiveFlag())
                .sandboxOnly(published.getSandboxOnlyFlag())
                .allowLocalProviderKeys(published.getAllowLocalProviderKeysFlag())
                .publishedAt(published.getPublishedAt())
                .build());
    }

    /**
     * 查询指定组织启用中的受管资源列表（脱敏视图，零明文密钥）。
     */
    @Operation(summary = "查询组织受管资源列表")
    @GetMapping("/org/{orgId}/resources")
    @SaCheckPermission("openwork:resource:query")
    public ResponseDTO<Object> listResources(@PathVariable("orgId") String orgId,
            @RequestParam(value="view",required=false) String view,
            @RequestParam(value="status",defaultValue="all") String status,
            @RequestParam(value="resourceType",required=false) String type,
            @RequestParam(value="keyword",required=false) String keyword,
            @RequestParam(value="pageNum",defaultValue="1") int page,
            @RequestParam(value="pageSize",defaultValue="20") int size) {
        return ResponseDTO.ok(managedResources.list(orgId,view,status,type,keyword,page,size));
    }

    /** 有编辑权限时才允许读取规范化的资源正文。 */
    @Operation(summary = "读取可编辑的受管资源")
    @GetMapping("/org/{orgId}/resources/{id}")
    @SaCheckPermission("openwork:resource:save")
    public ResponseDTO<Map<String,Object>> resourceDetail(@PathVariable("orgId") String orgId, @PathVariable("id") String id,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory) {
        return ResponseDTO.ok(managedResources.detail(orgId,id,directory));
    }

    /** 所有企业指令、模板和技能写入都要检查修订；旧表单不能覆盖正文。 */
    @Operation(summary = "保存或调整组织受管资源")
    @PostMapping("/org/{orgId}/resources/upsert")
    @SaCheckPermission("openwork:resource:save")
    public ResponseDTO<Map<String,Object>> upsertResource(@PathVariable("orgId") String orgId,
            @RequestBody Map<String,Object> body,
            @RequestAttribute(AdminOrgScopeInterceptor.DIRECTORY_ACCESS) boolean directory) {
        return ResponseDTO.ok(managedResources.save(orgId,body,directory,currentAdminActor()));
    }

    /** 审计人员无须获取成员管理权限。 */
    @Operation(summary = "查询可审计组织")
    @GetMapping("/audit-logs/context")
    @SaCheckPermission("openwork:audit:query")
    public ResponseDTO<List<Map<String,String>>> auditContext() {
        String bound = AdminOrgScopeInterceptor.resolveCurrentBoundOrgId();
        return ResponseDTO.ok(organizationFacade.listOrganizations(null).stream()
                .filter(org -> (bound == null || bound.equals(org.getId())) && "active".equals(org.getStatus()))
                .map(org -> Map.of("id", org.getId(), "name", org.getName(), "slug", org.getSlug())).toList());
    }

    /** 不返回消息正文或原文，失效和跨组织的编号均不提供明细。 */
    @Operation(summary = "按运行号查询问答处理记录")
    @GetMapping("/org/{orgId}/audit-logs/turns/{turnId}")
    @SaCheckPermission("openwork:audit:query")
    public ResponseDTO<Map<String, Object>> inspectTurn(@PathVariable("orgId") String orgId,
            @PathVariable("turnId") String turnId, @RequestAttribute(AdminOrgScopeInterceptor.USAGE_ACCESS) boolean usage) {
        var data = turnAudit.inspect(orgId, turnId, usage);
        var steps = auditLogService.search(orgId, 30, Map.of("turnId", turnId)).stream()
                .sorted(java.util.Comparator.comparing(com.haoz.openwork.den.module.audit.domain.entity.DenAuditLogEntity::getId))
                .map(log -> Map.of("action", log.getAction(), "time", log.getCreateTime())).toList();
        data.put("steps", steps);
        return ResponseDTO.ok(data);
    }

    /** 查询指定组织最近的控制面审计日志。 */
    @Operation(summary = "查询控制面审计日志")
    @GetMapping("/org/{orgId}/audit-logs")
    @SaCheckPermission("openwork:audit:query")
    public ResponseDTO<List<AdminAuditLogVO>> listAuditLogs(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "limit", defaultValue = "50") int limit, @RequestParam Map<String, String> filter) {
        List<AdminAuditLogVO> list = auditLogService.search(orgId, limit, filter).stream()
                .map(l -> AdminAuditLogVO.builder()
                        .id(l.getId())
                        .organizationId(l.getOrganizationId())
                        .actorId(l.getActorId())
                        .action(l.getAction())
                        .targetType(l.getTargetType())
                        .targetId(l.getTargetId())
                        .summaryJson(auditLogService.safeSummary(l))
                        .createTime(l.getCreateTime())
                        .build())
                .toList();
        return ResponseDTO.ok(list);
    }

    /**
     * 查询指定组织的企业受管 MCP 连接列表（脱敏视图）。
     */
    @Operation(summary = "查询组织 MCP 连接列表")
    @GetMapping("/org/{orgId}/mcp-connections")
    @SaCheckPermission("openwork:mcp:query")
    public ResponseDTO<List<DenMcpConnectionVO>> listMcpConnections(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(mcpConnectionService.listConnections(orgId, null, false));
    }

    /**
     * 获取常用企业 MCP 预设模板列表。
     */
    @Operation(summary = "查询 MCP 预设模板")
    @GetMapping("/mcp-connections/presets")
    @SaCheckPermission("openwork:mcp:query")
    public ResponseDTO<List<DenMcpPresetVO>> listMcpPresets() {
        return ResponseDTO.ok(mcpConnectionService.listPresets());
    }

    /**
     * 新增或更新组织受管 MCP 连接。
     */
    @Operation(summary = "保存组织 MCP 连接")
    @PostMapping("/org/{orgId}/mcp-connections/save")
    @SaCheckPermission("openwork:mcp:manage")
    public ResponseDTO<DenMcpConnectionVO> saveMcpConnection(
            @PathVariable("orgId") String orgId,
            @RequestBody DenMcpConnectionSaveForm form) {
        return ResponseDTO.ok(mcpConnectionService.saveConnection(orgId, form, currentAdminActor()));
    }

    /**
     * 服务端探测 MCP 端点能力与 OAuth 元数据（含 SSRF 防护）。
     */
    @Operation(summary = "探测 MCP 端点能力")
    @PostMapping("/mcp-connections/discover")
    @SaCheckPermission("openwork:mcp:manage")
    public ResponseDTO<DenMcpDiscoverVO> discoverMcp(@RequestBody DenMcpDiscoverForm form) {
        return ResponseDTO.ok(mcpConnectionService.discoverEndpoint(form != null ? form.getEndpointUrl() : null));
    }

    /**
     * 测试组织下指定 MCP 连接的实时连通性。
     */
    @Operation(summary = "测试 MCP 连接连通性")
    @PostMapping("/org/{orgId}/mcp-connections/{connectionId}/check")
    @SaCheckPermission("openwork:mcp:manage")
    public ResponseDTO<DenMcpCheckVO> checkMcpConnection(
            @PathVariable("orgId") String orgId,
            @PathVariable("connectionId") String connectionId) {
        return ResponseDTO.ok(mcpConnectionService.checkConnection(orgId, connectionId));
    }

    /**
     * 配置组织共享 MCP 凭据（AES-256-GCM 加密落库，零明文回显）。
     */
    @Operation(summary = "保存 MCP 组织共享凭据")
    @PostMapping("/org/{orgId}/mcp-connections/{connectionId}/shared-credential")
    @SaCheckPermission("openwork:mcp:manage")
    public ResponseDTO<DenMcpConnectionVO> saveMcpSharedCredential(
            @PathVariable("orgId") String orgId,
            @PathVariable("connectionId") String connectionId,
            @RequestBody DenMcpCredentialSaveForm form) {
        return ResponseDTO.ok(mcpCredentialService.saveSharedCredential(orgId, connectionId, form, currentAdminActor()));
    }

    /**
     * 查询组织的内部插件市场列表。
     */
    @Operation(summary = "查询组织内部插件市场列表")
    @GetMapping("/org/{orgId}/marketplaces")
    @SaCheckPermission("openwork:plugin:query")
    public ResponseDTO<List<DenMarketplaceVO>> listMarketplaces(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(pluginService.listMarketplaces(orgId, null));
    }

    /**
     * 新增或更新组织内部插件市场。
     */
    @Operation(summary = "保存组织内部插件市场")
    @PostMapping("/org/{orgId}/marketplaces/save")
    @SaCheckPermission("openwork:plugin:manage")
    public ResponseDTO<DenMarketplaceVO> saveMarketplace(
            @PathVariable("orgId") String orgId,
            @RequestBody DenMarketplaceSaveForm form) {
        return ResponseDTO.ok(pluginService.saveMarketplace(orgId, form, currentAdminActor()));
    }

    /**
     * 查询组织全部企业插件（含授权明细）。
     */
    @Operation(summary = "查询组织企业插件列表")
    @GetMapping("/org/{orgId}/plugins")
    @SaCheckPermission("openwork:plugin:query")
    public ResponseDTO<List<DenPluginVO>> listOrgPlugins(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(pluginService.listPlugins(orgId, null, "owner", null, true, true));
    }

    /**
     * 新增或更新企业插件。
     */
    @Operation(summary = "保存企业插件")
    @PostMapping("/org/{orgId}/plugins/save")
    @SaCheckPermission("openwork:plugin:manage")
    public ResponseDTO<DenPluginVO> saveOrgPlugin(
            @PathVariable("orgId") String orgId,
            @RequestBody DenPluginSaveForm form) {
        return ResponseDTO.ok(pluginService.savePlugin(orgId, form, currentAdminActor()));
    }

    /**
     * 归档或恢复企业插件。
     */
    @Operation(summary = "更新企业插件状态")
    @PostMapping("/org/{orgId}/plugins/{pluginId}/status")
    @SaCheckPermission("openwork:plugin:manage")
    public ResponseDTO<DenPluginVO> updateOrgPluginStatus(
            @PathVariable("orgId") String orgId,
            @PathVariable("pluginId") String pluginId,
            @RequestParam("status") String status) {
        return ResponseDTO.ok(pluginService.updatePluginStatus(orgId, pluginId, status, currentAdminActor()));
    }

    /**
     * 为企业插件新增成员或角色授权。
     */
    @Operation(summary = "企业插件授权")
    @PostMapping("/org/{orgId}/plugins/{pluginId}/access/grant")
    @SaCheckPermission("openwork:plugin:manage")
    public ResponseDTO<DenPluginAccessVO> grantOrgPluginAccess(
            @PathVariable("orgId") String orgId,
            @PathVariable("pluginId") String pluginId,
            @RequestBody DenPluginAccessGrantForm form) {
        return ResponseDTO.ok(pluginService.grantAccess(orgId, pluginId, form, currentAdminActor()));
    }

    /**
     * 撤销企业插件的指定授权记录。
     */
    @Operation(summary = "撤销企业插件授权")
    @PostMapping("/org/{orgId}/plugins/{pluginId}/access/{grantId}/revoke")
    @SaCheckPermission("openwork:plugin:manage")
    public ResponseDTO<String> revokeOrgPluginAccess(
            @PathVariable("orgId") String orgId,
            @PathVariable("pluginId") String pluginId,
            @PathVariable("grantId") String grantId) {
        pluginService.revokeAccess(orgId, pluginId, grantId, currentAdminActor());
        return ResponseDTO.ok("已撤销授权");
    }

    /**
     * 查询组织的 SSO 单点登录配置列表（零明文 Secret）。
     */
    @Operation(summary = "查询组织 SSO 配置列表")
    @GetMapping("/org/{orgId}/sso/providers")
    @SaCheckPermission("openwork:sso:query")
    public ResponseDTO<List<DenSsoProviderVO>> listSsoProviders(@PathVariable("orgId") String orgId) {
        return ResponseDTO.ok(ssoService.listProviders(orgId));
    }

    /**
     * 新增或更新组织的 OIDC/SAML 单点登录配置。
     */
    @Operation(summary = "保存组织 SSO 配置")
    @PostMapping("/org/{orgId}/sso/providers/save")
    @SaCheckPermission("openwork:sso:manage")
    public ResponseDTO<DenSsoProviderVO> saveSsoProvider(
            @PathVariable("orgId") String orgId,
            @RequestBody DenSsoProviderSaveForm form) {
        return ResponseDTO.ok(ssoService.saveProvider(orgId, form, currentAdminActor()));
    }

    /**
     * 查询组织的高危工具调用审批队列。
     */
    @Operation(summary = "查询工具审批队列")
    @GetMapping("/org/{orgId}/tool-approvals")
    @SaCheckPermission("openwork:approval:query")
    public ResponseDTO<List<DenToolApprovalVO>> listToolApprovals(
            @PathVariable("orgId") String orgId,
            @RequestParam(value = "status", required = false) String status) {
        return ResponseDTO.ok(toolApprovalService.listApprovals(orgId, null, true, status));
    }

    /**
     * 审批通过或驳回员工发起的高危工具调用申请。
     */
    @Operation(summary = "审批高危工具调用")
    @PostMapping("/org/{orgId}/tool-approvals/{approvalId}/decision")
    @SaCheckPermission("openwork:approval:review")
    public ResponseDTO<DenToolApprovalVO> decideToolApproval(
            @PathVariable("orgId") String orgId,
            @PathVariable("approvalId") String approvalId,
            @RequestBody DenToolApprovalDecisionForm form) {
        return ResponseDTO.ok(toolApprovalService.decide(orgId, approvalId, form, currentAdminActor()));
    }

    private AdminOrgVO toOrgVO(DenOrganizationEntity org) {
        return AdminOrgVO.builder()
                .id(org.getId())
                .slug(org.getSlug())
                .name(org.getName())
                .status(org.getStatus())
                .seatLimit(org.getSeatLimit())
                .activeMemberCount(organizationFacade.countActiveMembers(org.getId()))
                .createTime(org.getCreateTime())
                .build();
    }

    private String currentAdminActor() {
        Long id = SmartRequestUtil.getRequestUserId();
        return id != null ? "admin:" + id : "admin";
    }
}
