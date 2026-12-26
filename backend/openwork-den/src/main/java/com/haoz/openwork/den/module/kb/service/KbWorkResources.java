package com.haoz.openwork.den.module.kb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenWorkResourceFacade;
import com.haoz.openwork.den.module.kb.service.KbTurnService.Owner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 只在服务端解析企业选择。正文与实参仅随本次生成使用，历史绑定不存这些内容。
 * @author haoz
 * @date 2026-12-26
 */
@Component
@RequiredArgsConstructor
class KbWorkResources {
    private final DenWorkResourceFacade resources;

    /** 不可变的精确版本，用于受理、幂等和历史依赖校验。 */
    record Binding(String id, String kind, String revision, String version) {
        /** 只从已验权的服务端投影取值，不接收客户端声明的版本名。 */
        static Binding of(Map<String, Object> item, String kind) {
            if (!kind.equals(item.get("kind"))) throw invalid();
            return new Binding(item.get("id").toString(), kind, item.get("revision").toString(),
                    item.get("version").toString());
        }

        /** 为本人展示名称，名称只进入加密后的结果。 */
        Map<String, String> display(Map<String, Object> source) {
            return Map.of("id", id, "revision", revision, "version", version, "name", source.get("name").toString());
        }
    }

    /** 暂存本轮校验结果，避免把实参、指令和技能内容混入日志或明文审计。 */
    record Selection(String question, Map<String, Object> template, Map<String, Object> skill,
                     List<Map<String, Object>> instructions, Map<String, Object> values) {
        /** 稳定排序的指令与本轮显式选择组成唯一依赖集。 */
        List<Binding> bindings() {
            var result = new ArrayList<Binding>();
            if (template != null) result.add(Binding.of(template, "template"));
            if (skill != null) result.add(Binding.of(skill, "skill"));
            instructions.forEach(item -> result.add(Binding.of(item, "instruction")));
            return List.copyOf(result);
        }

        /** 由版本快照生成本人使用记录，未选择的项不返回。 */
        Map<String, Object> applied() {
            var result = new LinkedHashMap<String, Object>();
            if (template != null) result.put("template", Binding.of(template, "template").display(template));
            if (skill != null) result.put("skill", Binding.of(skill, "skill").display(skill));
            result.put("instructions", instructions.stream().map(i -> Binding.of(i, "instruction").display(i)).toList());
            return result;
        }

        /** 避免日志通过对象默认输出显示用户信息。 */
        @Override public String toString() { return "企业资源选择"; }
    }

    /** 变量只作为模板数据。员工补充说明与渲染结果分开，不能覆盖企业原件。 */
    Selection select(Owner owner, Map<String, Object> body) {
        var template = resolve(owner, body, "template");
        var skill = resolve(owner, body, "skill");
        var values = new TreeMap<String, Object>();
        Object raw = body.getOrDefault("question", "");
        if (!(raw instanceof String question) || question.length() > 6000) throw invalid();
        if (template != null) {
            var request = (Map<?, ?>) body.get("template");
            if (request.containsKey("values")) {
                if (!(request.get("values") instanceof Map<?, ?> variables) || variables.size() > 20) throw invalid();
                for (var entry : variables.entrySet()) {
                    if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof String text)
                            || text.length() > 2000) throw invalid();
                    values.put(key, text);
                }
            }
            String rendered = resources.render(owner.org(), owner.user(), template.get("id").toString(),
                    template.get("revision").toString(), values);
            question = rendered + (question.isBlank() ? "" : "\n" + question);
        }
        return new Selection(question, template, skill, resources.instructions(owner.org(), owner.user()), values);
    }

    /** 先复验归属和修订，拒绝用另一种资源、伪造正文或额外参数冒充选择。 */
    private Map<String, Object> resolve(Owner owner, Map<String, Object> body, String kind) {
        if (!body.containsKey(kind)) return null;
        var keys = "template".equals(kind) ? Set.of("id", "revision", "values") : Set.of("id", "revision");
        if (!(body.get(kind) instanceof Map<?, ?> ref) || !keys.containsAll(ref.keySet())
                || !(ref.get("id") instanceof String id) || !id.matches("[A-Za-z0-9_-]{1,40}")
                || !(ref.get("revision") instanceof String revision) || !revision.matches("[1-9][0-9]{0,18}")) {
            throw invalid();
        }
        var item = resources.resolve(owner.org(), owner.user(), id, revision);
        if (!kind.equals(item.get("kind"))) throw invalid();
        return item;
    }

    /** 新请求使用员工选定的精确修订，禁止借用其他轮次的权限版本。 */
    void check(Owner owner, JsonNode bindings, boolean pending) {
        check(owner, bindings, pending, MissingNode.getInstance());
    }

    /** 在途复验允许连续的纯授权修订，历史仍保留使用时的原始修订。 */
    void check(Owner owner, JsonNode bindings, boolean pending, JsonNode accessRevisions) {
        var instructions = new ArrayList<Binding>();
        for (var ref : bindings) {
            String id = ref.path("id").asText();
            var item = new Binding(id, ref.path("kind").asText(),
                    accessRevisions.path(id).asText(ref.path("revision").asText()), ref.path("version").asText());
            if (!pending) {
                if (!resources.authorized(owner.org(), owner.user(), item.id(), item.kind())) {
                    throw DenApiException.notFound("消息不可用");
                }
            } else if ("instruction".equals(item.kind())) {
                instructions.add(item);
            } else {
                var current = resources.resolve(owner.org(), owner.user(), item.id(), item.revision());
                if (!item.equals(Binding.of(current, item.kind()))) throw changed();
            }
        }
        if (pending && !instructions.equals(resources.instructions(owner.org(), owner.user()).stream()
                .map(item -> Binding.of(item, "instruction")).toList())) throw changed();
    }

    /** 旧版轮次只记录资源 ID，无法证明当时绑定的授权与修订，默认隔离。 */
    boolean unknownLegacySelection(ObjectNode meta) {
        var applied = meta.path("applied");
        return !meta.has("resources") && (applied.has("templateId") || applied.has("skillId")
                || !applied.path("mandatoryPromptIds").isEmpty());
    }

    /** 不暴露无权限的资源内容。 */
    private static DenApiException invalid() {
        return DenApiException.badRequest("invalid_scope", "请检查选择的企业资源和模板参数");
    }

    /** 同步后必须重新选择，不替员工确认更新的内容。 */
    private static DenApiException changed() {
        return DenApiException.conflict("revision_conflict", "企业资源已变化，请重新选择");
    }
}
