package com.haoz.openwork.den.module.resource.controller;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.security.McpJwtService;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade.ManagedWork;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.domain.form.DenMcpTokenForm;
import com.haoz.openwork.den.module.resource.domain.form.DenUpsertResourceForm;
import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import com.haoz.openwork.den.module.resource.domain.vo.DenMcpTokenVO;
import com.haoz.openwork.den.module.resource.domain.vo.DenPromptsVO;
import com.haoz.openwork.den.module.resource.domain.vo.DenResourceSnapshotVO;
import com.haoz.openwork.den.module.resource.service.DenManagedPromptService;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import com.haoz.openwork.den.module.resource.service.DenResourceReceiptService;
import com.haoz.openwork.den.module.resource.service.DenScriptlessSkillService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 受管资源（Skills/Plugins/MCP/Prompts）与短时 MCP 令牌下发接口（强类型 Form/VO）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequiredArgsConstructor
public class DenManagedResourceController {

    private final DenManagedResourceService resourceService;
    private final DenManagedPromptService promptService;
    private final DenScriptlessSkillService skillService;
    private final DenResourceReceiptService receipts;
    private final McpJwtService mcpJwtService;
    private final DenOrganizationFacade organizations;

    /** 登录终端应用完整快照后确认。 */
    @Operation(summary = "确认当前登录终端应用资源清单的结果")
    @PostMapping("/v1/resources/ack")
    public Map<String, String> acknowledge(@RequestHeader(value = "X-Work-Contract", required = false) String contract,
                                           @RequestBody Map<String, Object> body) {
        return receipts.acknowledge(DenRequestContextHolder.require(), contract, body);
    }

    /**
     * 拉取当前组织启用中的受管资源快照（对齐 MIT 客户端 /v1/resources 契约）。
     */
    @GetMapping("/v1/resources")
    public DenResourceSnapshotVO getResourceSnapshot(@RequestHeader(value = "X-Work-Contract", required = false) String contract) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (contract != null && !DenManagedResourceService.CONTRACT.equals(contract)) {
            throw DenApiException.conflict("unsupported_contract", "请升级客户端后重新同步");
        }
        var snapshot = resourceService.getResourceSnapshot(ctx.getOrganizationId(), ctx.getUserId());
        if (contract == null) {
            snapshot.setContract(null);
            snapshot.getResources().setKnowledgeBases(null);
        }
        return snapshot;
    }

    /**
     * 拉取当前组织内当前员工有权使用的企业提示词与强制指令列表（PRM-01/PRM-02）。
     */
    @GetMapping("/v1/me/prompts")
    public Map<String, Object> listMyPrompts() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return Map.of("prompts", promptService.listAuthorizedPrompts(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole()));
    }

    /**
     * 校验模板变量并渲染预览正文（PRM-03，变量值仅作数据填充）。
     */
    @PostMapping("/v1/me/prompts/{promptId}/render")
    @SuppressWarnings("unchecked")
    public Map<String, Object> renderMyPrompt(
            @PathVariable("promptId") String promptId,
            @RequestBody(required = false) Map<String, Object> body) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        Map<String, Object> vars = body != null && body.get("variables") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : (body != null ? body : Map.of());
        return promptService.renderTemplate(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole(), promptId, vars);
    }

    /**
     * 拉取当前组织内当前员工有权使用的无脚本企业技能列表（SKL-02）。
     */
    @GetMapping("/v1/me/skills")
    public Map<String, Object> listMySkills() {
        DenRequestContext ctx = DenRequestContextHolder.require();
        return Map.of("skills", skillService.listAuthorizedSkills(
                ctx.getOrganizationId(), ctx.getUserId(), ctx.getRole()));
    }

    /**
     * 签发 15 分钟有效的短时 MCP 访问令牌（签名 HS256 JWT，绑定组织与用户）。
     */
    @PostMapping("/v1/mcp/token")
    public DenMcpTokenVO mintMcpToken(@RequestBody(required = false) DenMcpTokenForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        var mode = organizations.managedWork(ctx.getOrganizationId());
        List<String> scopes = form != null && form.getScopes() != null && !form.getScopes().isEmpty()
                ? form.getScopes() : List.of("mcp:read");
        if (mode == ManagedWork.DISABLED || scopes.stream().anyMatch(scope -> !"mcp:read".equals(scope))) {
            throw new DenApiException(403, "feature_disabled", "未开放此工具范围");
        }

        McpJwtService.MintedToken minted = mcpJwtService.mint(ctx.getUserId(), ctx.getOrganizationId(), scopes);
        return DenMcpTokenVO.builder()
                .token(minted.token())
                .expiresAt(minted.expiresAt().toString())
                .organizationId(ctx.getOrganizationId())
                .scopes(scopes)
                .resource("urn:haoz-work:mcp:" + ctx.getOrganizationId())
                .build();
    }

    /**
     * 组织管理员新增或更新受管资源。
     */
    @PostMapping("/v1/org/resources")
    public DenManagedResourceVO upsertOrgResource(@RequestBody DenUpsertResourceForm form) {
        DenRequestContext ctx = DenRequestContextHolder.require();
        if (!"owner".equals(ctx.getRole()) && !"admin".equals(ctx.getRole())) {
            throw DenApiException.forbidden("仅组织管理员可管理受管资源");
        }
        DenManagedResourceEntity saved = resourceService.upsertResource(
                ctx.getOrganizationId(),
                form.getResourceType(),
                form.getResourceKey(),
                form.getName(),
                form.getVersion(),
                form.getPayload() != null ? form.getPayload() : Map.of(),
                form.getSecret(),
                form.getEnabled(),
                ctx.getUserId());
        return resourceService.toSafeView(saved);
    }
}
