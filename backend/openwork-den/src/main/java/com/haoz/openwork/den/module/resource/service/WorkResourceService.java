package com.haoz.openwork.den.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenWorkResourceFacade;
import com.haoz.openwork.den.module.resource.dao.DenManagedResourceDao;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.domain.vo.DenManagedResourceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 清单、按需详情、问答和历史复验共用同一个授权投影。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkResourceService implements DenWorkResourceFacade {
    private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
    static final Set<String> TYPES = Set.of("prompt","skill");
    private final DenManagedResourceDao dao;
    private final DenOrganizationFacade organizations;
    private final DenManagedPromptService prompts;
    private final DenScriptlessSkillService skills;
    private final ObjectMapper mapper;

    /** 一次解析组织资源，按成员筛选时不再逐行回表。 */
    record Resource(DenManagedResourceEntity row, WorkResourceAccess access, Map<String,Object> payload) {
        /** 审核通过的内容与业务类型一致。 */
        String kind() {
            return (String) payload.get("kind");
        }

        /** 不向员工返回管理范围、原始正文或加密状态。 */
        @SuppressWarnings("unchecked")
        DenManagedResourceVO metadata() {
            return DenManagedResourceVO.builder().id(row.getId()).resourceType(row.getResourceType())
                    .name(row.getName()).kind(kind()).version(row.getVersion()).revision(row.getRevision().toString())
                    .description((String)payload.get("description")).example((String)payload.get("example"))
                    .variables((List<Map<String,Object>>)payload.get("variables")).build();
        }
    }

    /** 错误的历史配置只能待核准，决不解释为全员。 */
    WorkResourceAccess access(DenManagedResourceEntity row) {
        if (row.getAccessScope() == null) return null;
        try {
            var input = parse(row.getAccessScope());
            if (!input.containsKey("userIds") || input.containsKey("memberIds")) return null;
            return WorkResourceAccess.parse(input, WorkResourceAccess.NONE, true);
        } catch (DenApiException invalid) {
            return null;
        }
    }

    /** 读取受管数据时拒绝未知旧协议字段，旧记录不能用空表单覆盖。 */
    Resource approved(DenManagedResourceEntity row) {
        var rules = access(row);
        if (rules == null || !TYPES.contains(row.getResourceType())) return null;
        var payload = parse(row.getPayloadJson());
        if (!Integer.valueOf(1).equals(payload.get("schemaVersion"))) return null;
        if ("skill".equals(row.getResourceType())) {
            if (!"skill".equals(payload.get("kind")) || !payload.keySet().equals(Set.of(
                    "schemaVersion","kind","name","description","body","example","sourceDigest"))
                    || !(payload.get("body") instanceof String body) || body.isBlank()) return null;
        } else {
            try {
                payload = prompts.normalize(payload);
            } catch (DenApiException invalid) {
                return null;
            }
        }
        return new Resource(row,rules,payload);
    }

    /** 只读取目标组织的记录，先校验归属再处理版本。 */
    DenManagedResourceEntity get(String org, String id) {
        if (id == null || id.isBlank()) throw missing();
        var row = dao.selectOne(new LambdaQueryWrapper<DenManagedResourceEntity>()
                .eq(DenManagedResourceEntity::getOrganizationId,org).eq(DenManagedResourceEntity::getId,id));
        if (row == null) throw missing();
        return row;
    }

    /** 管理详情和内部对象使用，不向员工直接暴露载荷。 */
    Map<String,Object> parse(String data) {
        try {
            var parsed = mapper.readValue(data,MAP);
            return parsed == null ? Map.of() : parsed;
        } catch (JsonProcessingException invalid) {
            return Map.of();
        }
    }

    /** 按固定顺序批量加载有效资源。 */
    List<Resource> published(String org) {
        return dao.selectList(new LambdaQueryWrapper<DenManagedResourceEntity>()
                        .eq(DenManagedResourceEntity::getOrganizationId,org)
                        .in(DenManagedResourceEntity::getResourceType,TYPES)
                        .eq(DenManagedResourceEntity::getEnabledFlag,true)
                        .isNotNull(DenManagedResourceEntity::getAccessScope)
                        .orderByAsc(DenManagedResourceEntity::getResourceType,DenManagedResourceEntity::getId))
                .stream().map(this::approved).filter(java.util.Objects::nonNull).toList();
    }

    /** 使用服务端最新角色，不信任客户端或历史轮次的身份声明。 */
    private Resource require(String org, String user, String id) {
        var member = organizations.requireActiveMembership(org,user);
        var row = get(org,id);
        var resource = approved(row);
        if (resource == null || !Boolean.TRUE.equals(row.getEnabledFlag())
                || !organizations.resourceFeatures(org).allows(row.getResourceType())
                || resource.access().sources(user,member.getRole()).isEmpty()) throw missing();
        return resource;
    }

    /** 已授权历史检查用途，不把显示版本号用作授权凭证。 */
    @Override
    public boolean authorized(String org, String user, String id, String kind) {
        try {
            return require(org,user,id).kind().equals(kind);
        } catch (DenApiException invalid) {
            if (invalid.getHttpStatus() == 403 || invalid.getHttpStatus() == 404) return false;
            throw invalid;
        }
    }

    /** 只有当前仍获授权的模板和无脚本技能允许查看正文。 */
    @Override
    public Map<String,Object> resolve(String org, String user, String id, String revision) {
        var resource = require(org,user,id);
        if ("instruction".equals(resource.kind())) throw missing();
        if (!resource.row().getRevision().toString().equals(revision)) {
            throw DenApiException.conflict("revision_conflict","企业资源已更新，请重新选择");
        }
        var details = details(resource);
        if ("skill".equals(resource.kind())) {
            String body = (String)resource.payload().get("body");
            details.put("body",body);
            details.put("steps",skills.steps(body));
        } else {
            details.put("content",resource.payload().get("content"));
            details.put("variables",resource.payload().get("variables"));
        }
        return details;
    }

    /** 服务端再次渲染，绝不使用客户端预览结果作指令。 */
    @Override
    public String render(String org, String user, String id, String revision, Map<String,Object> values) {
        return prompts.render(resolve(org,user,id,revision),values);
    }

    /** 已启用的强制指令遇到组织关停时阻断推理，不能悄悄跳过。 */
    @Override
    public List<Map<String,Object>> instructions(String org, String user) {
        var member = organizations.requireActiveMembership(org,user);
        var applicable = published(org).stream()
                .filter(r -> "instruction".equals(r.kind()) && !r.access().sources(user,member.getRole()).isEmpty())
                .sorted(Comparator.comparingInt((Resource r) -> (int)r.payload().get("priority"))
                        .thenComparing(r -> r.row().getId())).toList();
        if (!applicable.isEmpty() && !organizations.resourceFeatures(org).allows("prompt")) {
            throw new DenApiException(403,"feature_disabled","企业指令已暂停，请联系管理员");
        }
        return applicable.stream().map(r -> {
            var view = details(r);
            view.put("content",r.payload().get("content"));
            view.put("source","all_members".equals(r.access().mode()) ? "organization" : "member");
            return view;
        }).toList();
    }

    /** 投影员工可核对的版本和用途。 */
    private Map<String,Object> details(Resource resource) {
        var row = resource.row();
        var result = new LinkedHashMap<String,Object>();
        result.put("id",row.getId());
        result.put("name",row.getName());
        result.put("version",row.getVersion());
        result.put("revision",row.getRevision().toString());
        result.put("kind",resource.kind());
        result.put("description",resource.payload().get("description"));
        result.put("example",resource.payload().get("example"));
        return result;
    }

    /** 跨组织、未授权和不存在统一处理。 */
    private DenApiException missing() {
        return DenApiException.notFound("资源不存在或已不可用");
    }
}
