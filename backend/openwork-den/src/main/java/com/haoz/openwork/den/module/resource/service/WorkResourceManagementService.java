package com.haoz.openwork.den.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.api.DenOrganizationFacade.AccessChange;
import com.haoz.openwork.den.api.WorkResourceAccessChanged;
import com.haoz.openwork.den.api.WorkResourceRevoked;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.resource.dao.DenManagedResourceDao;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import com.haoz.openwork.den.module.resource.domain.form.DenUpsertResourceForm;
import com.haoz.openwork.den.module.resource.service.WorkResourceService.Resource;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 受管资源管理只在组织策略锁内修改内容、权限、修订及历史授权。 */
@Service
@RequiredArgsConstructor
public class WorkResourceManagementService {
    private final DenManagedResourceDao dao;
    private final DenOrganizationFacade organizations;
    private final DenAuditLogService audit;
    private final WorkResourceService work;
    private final DenManagedResourceService legacy;
    private final DenManagedPromptService prompts;
    private final DenScriptlessSkillService skills;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;

    /** 管理列表只返回摘要，查询菜单本身不能读取正文或名单。 */
    @Transactional(readOnly = true)
    public Object list(String org, String view, String status, String type, String keyword, int page, int size) {
        if (page<1 || size<1 || size>100 || !Set.of("all","enabled","disabled").contains(status)) throw invalid();
        var query = new LambdaQueryWrapper<DenManagedResourceEntity>()
                .eq(DenManagedResourceEntity::getOrganizationId,org)
                .orderByDesc(DenManagedResourceEntity::getUpdateTime).orderByAsc(DenManagedResourceEntity::getId);
        if (!"manage".equals(view)) {
            return dao.selectList(query.eq(DenManagedResourceEntity::getEnabledFlag,true)).stream()
                    .map(this::summary).toList();
        }
        if (!"all".equals(status)) query.eq(DenManagedResourceEntity::getEnabledFlag,"enabled".equals(status));
        if (type != null && !type.isBlank()) {
            if ("template".equals(type) || "instruction".equals(type)) {
                query.eq(DenManagedResourceEntity::getResourceType,"prompt")
                        .isNotNull(DenManagedResourceEntity::getAccessScope).apply("payload_json->>'kind'={0}",type);
            } else query.eq(DenManagedResourceEntity::getResourceType,type);
        }
        if (keyword != null && !keyword.isBlank()) {
            query.and(q -> q.like(DenManagedResourceEntity::getName,keyword.strip())
                    .or().like(DenManagedResourceEntity::getResourceKey,keyword.strip()));
        }
        var records = dao.selectPage(new Page<>(page,size),query);
        return Map.of("list",records.getRecords().stream().map(this::summary).toList(),"total",records.getTotal());
    }

    /** 按当前记录判断是否可无损编辑，不解析或展示未核准的任意历史配置。 */
    private Map<String,Object> summary(DenManagedResourceEntity row) {
        var result = new LinkedHashMap<String,Object>();
        var resource = work.approved(row);
        boolean managed = WorkResourceService.TYPES.contains(row.getResourceType());
        boolean pending = managed && resource == null;
        result.put("id",row.getId());
        result.put("resourceKey",row.getResourceKey());
        result.put("resourceType",row.getResourceType());
        result.put("kind",resource == null ? row.getResourceType() : resource.kind());
        result.put("name",row.getName());
        result.put("version",row.getVersion());
        result.put("revision",row.getRevision().toString());
        result.put("legacyState",pending ? "pending_review" : "ready");
        result.put("enabled",row.getEnabledFlag());
        result.put("hasSecret",row.getSecretEnc()!=null);
        result.put("updatedAt",row.getUpdateTime());
        String scope = pending ? "待核准，未分发" : "原有组织策略";
        if (resource != null) {
            var access = resource.access();
            scope = "all_members".equals(access.mode()) ? "全员"
                    : access.roles().isEmpty() && access.userIds().isEmpty() ? "无人可用"
                    : access.roles().size() + " 个角色、" + access.userIds().size() + " 名指定成员";
        }
        result.put("scopeSummary",scope);
        return result;
    }

    /** 分型返回可编辑字段，旧插件和 MCP 沿用原有编辑契约。 */
    @Transactional(readOnly = true)
    public Map<String,Object> detail(String org, String id, boolean directory) {
        var row = work.get(org,id);
        var result = summary(row);
        if (!WorkResourceService.TYPES.contains(row.getResourceType())) {
            result.put("payload",work.parse(row.getPayloadJson()));
            return result;
        }
        var resource = work.approved(row);
        if (resource == null) {
            result.put("reason","旧资源尚未核准，原始配置只读，请核对后用新键建立受管版本");
            return result;
        }
        result.put("access",resource.access().view(directory));
        var payload = resource.payload();
        if ("skill".equals(resource.kind())) {
            payload = Map.of("schemaVersion",1,"kind","skill","example",payload.get("example"),
                    "rawMarkdown",skills.markdown(payload,row.getVersion()));
        }
        result.put("payload",payload);
        return result;
    }

    /** 校验新建或编辑身份，拒绝按同名键无条件覆盖。 */
    private Resource existing(String org, String type, Map<String,Object> form) {
        if (!WorkResourceService.TYPES.contains(type)) throw invalid();
        var expected = String.valueOf(form.get("expectedRevision"));
        if (form.get("id") == null) {
            if (!"0".equals(expected)) throw conflict();
            return null;
        }
        var row = work.get(org,text(form,"id",40));
        if (!row.getResourceType().equals(type) || !row.getRevision().toString().equals(expected)) throw conflict();
        var previous = work.approved(row);
        if (previous == null) throw DenApiException.badRequest("pending_review","历史配置待核准，不可直接覆盖");
        return previous;
    }

    /** 按业务类型校验预览，纯文本处理不写库、不请求模型。 */
    @Transactional(readOnly = true)
    public Map<String,Object> preview(String org, Map<String,Object> form, boolean directory) {
        String mode = text(form,"mode",32);
        if ("skillImport".equals(mode)) {
            return skills.parseAndValidateSkillMarkdown(form.get("rawMarkdown") instanceof String raw ? raw : null);
        }
        if ("template".equals(mode)) {
            var payload = prompts.normalize(object(form.get("payload")));
            var content = "template".equals(payload.get("kind"))
                    ? prompts.render(payload,object(form.getOrDefault("values",Map.of()))) : payload.get("content");
            return Map.of("renderedContent",content);
        }
        if (!"access".equals(mode)) throw invalid();
        String type = text(form,"kind",32);
        var before = existing(org,type,form);
        var old = before == null ? WorkResourceAccess.NONE : before.access();
        var members = organizations.listOrganizationMembers(org);
        var selected = WorkResourceAccess.parse(object(form.get("access")),old,directory);
        selected.validate(members);
        boolean enabled = enabled(form,before == null || before.row().getEnabledFlag());
        var impact = effective(before).compare(enabled ? selected : WorkResourceAccess.NONE,members);
        var result = new LinkedHashMap<>(impact.counts());
        var overlap = work.published(org).stream().filter(resource -> "instruction".equals(resource.kind())
                        && !resource.row().getId().equals(form.get("id"))
                        && members.stream().anyMatch(member -> "active".equals(member.status())
                        && !selected.sources(member.userId(),member.role()).isEmpty()
                        && !resource.access().sources(member.userId(),member.role()).isEmpty()))
                .sorted(Comparator.comparingInt((Resource r) -> (int)r.payload().get("priority"))
                        .thenComparing(r -> r.row().getId()))
                .map(r -> Map.of("name",r.row().getName(),"priority",r.payload().get("priority"),"version",r.row().getVersion()))
                .toList();
        result.put("overlappingInstructions",overlap);
        return result;
    }

    /** 新建、完整编辑、启停和仅修改授权均从此入口进入；插件、MCP 单独委托原服务。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> save(String org, Map<String,Object> form, boolean directory, String actor) {
        String type = text(form,"resourceType",24);
        organizations.lockPolicy(org,true);
        if (!organizations.isActiveOrganization(org)) throw DenApiException.forbidden("组织未启用");
        if ("plugin".equals(type) || "mcp".equals(type)) {
            var data = json.convertValue(form,DenUpsertResourceForm.class);
            var item = legacy.upsertResource(org,type,data.getResourceKey(),data.getName(),data.getVersion(),
                    data.getPayload(),data.getSecret(),data.getEnabled(),actor);
            return summary(work.get(org,item.getId()));
        }
        if (form.containsKey("secret") || form.containsKey("secretEnc")) throw invalid();
        var before = existing(org,type,form);
        String action = textOr(form,"action","save",32);
        boolean full = "save".equals(action);
        if (!full && (before == null || !Set.of("setAccess","disable","enable").contains(action))) throw invalid();
        var row = before == null ? create(org,type,form) : before.row();
        var old = before == null ? WorkResourceAccess.NONE : before.access();
        var previous = effective(before);
        boolean enabled = switch (action) {
            case "disable" -> false;
            case "enable" -> true;
            default -> full ? enabled(form,before != null && row.getEnabledFlag()) : row.getEnabledFlag();
        };
        boolean editAccess = full || "setAccess".equals(action);
        if ("setAccess".equals(action) && !form.containsKey("access")) throw invalid();
        var access = editAccess && form.containsKey("access")
                ? WorkResourceAccess.parse(object(form.get("access")),old,directory) : old;
        var members = organizations.listOrganizationMembers(org);
        if (editAccess || enabled) access.validate(members);
        var impact = previous.compare(enabled ? access : WorkResourceAccess.NONE,members);
        if (enabled && !organizations.resourceFeatures(org).allows(type)) {
            throw new DenApiException(403,"feature_disabled","请先为当前组织开启对应的受管资源能力");
        }
        if (enabled && impact.total()==0 && (before==null || !row.getEnabledFlag() || !Boolean.TRUE.equals(form.get("confirmEmpty")))) {
            throw DenApiException.badRequest("empty_access","启用时需要有效使用者，已启用项撤至无人需要单独确认");
        }
        var payload = full ? normalize(type,form) : before.payload();
        String name = full ? text(form,"name",128) : row.getName();
        String version = full ? text(form,"version",32) : row.getVersion();
        boolean accessOnly = false;
        if (before != null) {
            if (full && !row.getResourceKey().equals(text(form,"resourceKey",128))) throw invalid();
            if (!payload.get("kind").equals(before.kind())) {
                throw DenApiException.badRequest("invalid_resource","更换用途请新建资源并重新核准授权");
            }
            if ("skill".equals(type) && sameSkill(before.payload(),payload)) payload = before.payload();
            boolean unchangedContent = row.getEnabledFlag()==enabled && row.getName().equals(name)
                    && row.getVersion().equals(version) && before.payload().equals(payload);
            if (unchangedContent && old.equals(access)) return summary(row);
            accessOnly = enabled && unchangedContent;
        }
        row.setName(name);
        row.setVersion(version);
        row.setPayloadJson(encode(payload));
        row.setEnabledFlag(enabled);
        row.setAccessScope(encode(access.view(true)));
        row.setUpdateTime(LocalDateTime.now());
        if (before == null) dao.insert(row);
        else update(row);
        if (!impact.removed().isEmpty()) events.publishEvent(new WorkResourceRevoked(org,row.getId(),impact.removed()));
        // 已失权轮次先取消；剩余轮次只延续纯权限变更，不跨越正文、名称、版本或启停。
        if (accessOnly) events.publishEvent(new WorkResourceAccessChanged(org,row.getId(),row.getRevision()));
        audit.record(org,actor,before == null ? "resource.create" : "resource.update",type,row.getId(),
                Map.of("revision",row.getRevision().toString(),"enabled",enabled,"scopeDelta",impact.counts(),
                        "traceId",UlidGenerator.nextId("req"),"result","saved","changedFields",action));
        return summary(row);
    }

    /** 离职时同时删除个人规则，角色变化只撤回已没有其他来源的旧轮次。 */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void membershipChanged(AccessChange change) {
        String org = change.organizationId(), user = change.userId();
        if (user == null) return;
        var rows = dao.selectList(new LambdaQueryWrapper<DenManagedResourceEntity>()
                .eq(DenManagedResourceEntity::getOrganizationId,org)
                .in(DenManagedResourceEntity::getResourceType,WorkResourceService.TYPES)
                .isNotNull(DenManagedResourceEntity::getAccessScope).orderByAsc(DenManagedResourceEntity::getId));
        for (var row : rows) {
            var rules = work.access(row);
            if (rules == null) continue;
            if (change.currentRole() == null) {
                if (!rules.userIds().contains(user)) continue;
                var next = new WorkResourceAccess(rules.mode(),rules.roles(),rules.userIds().stream().filter(id -> !id.equals(user)).toList());
                row.setAccessScope(encode(next.view(true)));
                row.setUpdateTime(LocalDateTime.now());
                update(row);
                if (row.getEnabledFlag()) events.publishEvent(new WorkResourceAccessChanged(org,row.getId(),row.getRevision()));
                audit.record(org,"system","resource.revoke",row.getResourceType(),row.getId(),
                        Map.of("revision",row.getRevision().toString(),"traceId",UlidGenerator.nextId("req"),"result","revoked"));
            } else if (row.getEnabledFlag() && !rules.sources(user,change.previousRole()).isEmpty()
                    && rules.sources(user,change.currentRole()).isEmpty()) {
                events.publishEvent(new WorkResourceRevoked(org,row.getId(),Set.of(user)));
            }
        }
    }

    /** 新建必须以新键写入，组织锁保证并发新建不会互相覆盖。 */
    private DenManagedResourceEntity create(String org, String type, Map<String,Object> form) {
        String key = text(form,"resourceKey",128);
        if (dao.exists(new LambdaQueryWrapper<DenManagedResourceEntity>()
                .eq(DenManagedResourceEntity::getOrganizationId,org).eq(DenManagedResourceEntity::getResourceType,type)
                .eq(DenManagedResourceEntity::getResourceKey,key))) throw conflict();
        var row = new DenManagedResourceEntity();
        row.setOrganizationId(org);
        row.setResourceType(type);
        row.setResourceKey(key);
        row.setId(UlidGenerator.nextId("res"));
        row.setRevision(1L);
        row.setCreateTime(LocalDateTime.now());
        return row;
    }

    /** 唯一更新条件同时限定组织、记录、旧修订。 */
    private void update(DenManagedResourceEntity row) {
        long oldRevision = row.getRevision();
        row.setRevision(Math.addExact(oldRevision,1));
        if (dao.update(row,new LambdaUpdateWrapper<DenManagedResourceEntity>()
                .eq(DenManagedResourceEntity::getOrganizationId,row.getOrganizationId())
                .eq(DenManagedResourceEntity::getId,row.getId())
                .eq(DenManagedResourceEntity::getRevision,oldRevision)) != 1) throw conflict();
    }

    /** 导入时保留初次来源摘要，表单重建的等价 YAML 不应造成空改版。 */
    private boolean sameSkill(Map<String,Object> old, Map<String,Object> next) {
        return List.of("name","description","body","example").stream().allMatch(key -> Objects.equals(old.get(key),next.get(key)));
    }

    /** 停用状态下授权不生效。 */
    private WorkResourceAccess effective(Resource resource) {
        return resource != null && resource.row().getEnabledFlag() ? resource.access() : WorkResourceAccess.NONE;
    }

    /** 保存重新核验分型内容，不信任预览结论。 */
    private Map<String,Object> normalize(String type, Map<String,Object> form) {
        var payload = object(form.get("payload"));
        return "skill".equals(type) ? skills.normalize(payload) : prompts.normalize(payload);
    }

    /** 默认停用，非法类型不自动转换。 */
    private boolean enabled(Map<String,Object> form, boolean fallback) {
        if (!(form.getOrDefault("enabled",fallback) instanceof Boolean value)) throw invalid();
        return value;
    }

    /** 将规范化后的纯数据交给 JSONB 类型处理器。 */
    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw invalid();
        }
    }

    /** 严格区分空集合和缺失的表单对象。 */
    @SuppressWarnings("unchecked")
    private Map<String,Object> object(Object raw) {
        if (!(raw instanceof Map<?,?> map)) throw invalid();
        return (Map<String,Object>)map;
    }

    /** 文本不可从对象或数字隐式转换。 */
    private String text(Map<String,Object> form, String key, int max) {
        if (!(form.get(key) instanceof String value) || value.isBlank() || value.length()>max || value.indexOf(0)>=0) {
            throw DenApiException.badRequest("invalid_resource","请检查字段 " + key + "，必填且长度上限 " + max);
        }
        return value.strip();
    }

    /** 缺省参数才使用默认值。 */
    private String textOr(Map<String,Object> form, String key, String fallback, int max) {
        return form.containsKey(key) ? text(form,key,max) : fallback;
    }

    /** 澄清并发冲突，不返回其他人的编辑内容。 */
    private DenApiException conflict() {
        return DenApiException.conflict("resource_revision_conflict","资源键重复或修订已变化，请刷新后重新确认");
    }

    /** 格式错误不包含原始敏感数据。 */
    private DenApiException invalid() {
        return DenApiException.badRequest("invalid_resource","请检查资源类型、授权和表单字段");
    }
}
