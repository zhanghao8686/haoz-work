package com.haoz.openwork.den.module.resource.service;

import com.haoz.openwork.common.exception.DenApiException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 预览、保存、发送共用同一套声明校验和单次渲染规则。 */
@Service
public class DenManagedPromptService {
    private static final Pattern KEY = Pattern.compile("[\\p{IsHan}A-Za-z0-9_]{1,128}");
    private static final Pattern SLOT = Pattern.compile("\\{\\{(" + KEY.pattern() + ")}}");
    private static final Set<String> FIELDS = Set.of("schemaVersion","kind","description","content","priority","example","variables");
    private static final Set<String> DEFINITION = Set.of("key","label","type","required","options","defaultValue");

    /** 只接受声明过的字段；强制指令不允许包含可替换变量。 */
    public Map<String,Object> normalize(Map<String,Object> input) {
        if (!FIELDS.containsAll(input.keySet()) || !Integer.valueOf(1).equals(input.get("schemaVersion"))) {
            throw invalid("请使用当前版本的提示词表单");
        }
        String kind = text(input.get("kind"),32,true);
        String content = text(input.get("content"),8000,true);
        var out = new LinkedHashMap<String,Object>();
        out.put("schemaVersion",1);
        out.put("kind",kind);
        out.put("description",text(input.get("description"),500,true));
        out.put("content",content);
        out.put("example",text(input.get("example"),2000,false));
        var names = new LinkedHashSet<String>();
        Matcher matcher = SLOT.matcher(content);
        int cursor = 0;
        while (matcher.find()) {
            rejectExpression(content.substring(cursor,matcher.start()));
            names.add(matcher.group(1));
            cursor = matcher.end();
        }
        rejectExpression(content.substring(cursor));
        if ("instruction".equals(kind)) {
            if (!names.isEmpty() || !List.of().equals(input.getOrDefault("variables",List.of()))) {
                throw invalid("企业指令不接受变量");
            }
            if (!(input.get("priority") instanceof Integer priority)) throw invalid("请填写整数生效顺序");
            out.put("priority",priority);
        } else if ("template".equals(kind)) {
            if (!(input.get("variables") instanceof List<?> list) || list.size() > 20) throw invalid("最多声明 20 个变量");
            var declarations = new LinkedHashSet<String>();
            var definitions = new ArrayList<Map<String,Object>>();
            for (var item : list) {
                if (!(item instanceof Map<?,?> raw) || !DEFINITION.containsAll(raw.keySet())) throw invalid("变量定义格式错误");
                var def = variable(raw);
                if (!declarations.add((String) def.get("key"))) throw invalid("请删除重复的变量标识");
                definitions.add(def);
            }
            if (!declarations.equals(names)) throw invalid("正文占位符与变量声明须一一对应");
            out.put("variables",definitions);
        } else throw invalid("请选择企业指令或员工模板");
        return out;
    }

    /** 模板仅支持简单的双花括号，拒绝未配对标记、表达式、嵌套和对象访问。 */
    private static void rejectExpression(String literal) {
        if (literal.contains("{{") || literal.contains("}}") || literal.endsWith("{") || literal.startsWith("}")) {
            throw invalid("模板只允许使用 {{标识}} 格式的占位符");
        }
    }

    /** 标识和选项均不可重复，默认值也须通过实际发送时的类型校验。 */
    private Map<String,Object> variable(Map<?,?> raw) {
        var def = new LinkedHashMap<String,Object>();
        String key = text(raw.get("key"),128,true);
        if (!KEY.matcher(key).matches()) throw invalid("变量标识只允许中文、字母、数字和下划线");
        String type = text(raw.get("type"),16,true);
        if (!Set.of("text","date","select").contains(type)) throw invalid("不支持的变量类型");
        if (raw.containsKey("required") && !(raw.get("required") instanceof Boolean)) throw invalid("必填标记格式错误");
        String label = text(raw.get("label"),128,false);
        def.put("key",key);
        def.put("label",label.isEmpty() ? key : label);
        def.put("type",type);
        def.put("required",Boolean.TRUE.equals(raw.get("required")));
        if ("select".equals(type)) {
            if (!(raw.get("options") instanceof List<?> items) || items.isEmpty() || items.size() > 50) {
                throw invalid("单选变量必须包含 1 至 50 个选项");
            }
            var choices = new LinkedHashSet<String>();
            for (Object item : items) {
                if (!choices.add(text(item,2000,true))) throw invalid("请删除重复选项");
            }
            def.put("options",List.copyOf(choices));
        } else if (raw.containsKey("options") && !List.of().equals(raw.get("options"))) {
            throw invalid("只有单选变量可填写选项");
        }
        String fallback = text(raw.get("defaultValue"),2000,false);
        if (!fallback.isEmpty()) {
            validateValue(def,fallback);
            def.put("defaultValue",fallback);
        }
        return def;
    }

    /** 非空日期须为真实日历日期，单选只能从当前发布的选项取值。 */
    private static void validateValue(Map<String,Object> definition, String value) {
        if ("date".equals(definition.get("type"))) {
            if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || value.startsWith("0000")) throw invalid("日期须为 YYYY-MM-DD");
            try {
                LocalDate.parse(value);
            } catch (DateTimeParseException ex) {
                throw invalid("日期不存在，请核对年月日");
            }
        }
        if ("select".equals(definition.get("type")) && !((List<?>)definition.get("options")).contains(value)) {
            throw invalid("请选择列表中的选项");
        }
    }

    /** 只扫描企业原文，用户填入的花括号、美元符或反斜线全部按字面值保留。 */
    @SuppressWarnings("unchecked")
    public String render(Map<String,Object> prompt, Map<String,Object> values) {
        if (!"template".equals(prompt.get("kind")) || values == null) throw invalid("请选择可填写的模板");
        var resolved = new LinkedHashMap<String,String>();
        for (var def : (List<Map<String,Object>>) prompt.get("variables")) {
            String key = (String) def.get("key");
            if (values.containsKey(key) && !(values.get(key) instanceof String)) throw invalid("模板变量须为文本");
            String value = text(values.getOrDefault(key,def.get("defaultValue")),2000,false);
            if (value.isEmpty() && Boolean.TRUE.equals(def.get("required"))) throw invalid("请填写必填项 " + def.get("label"));
            if (!value.isEmpty()) validateValue(def,value);
            resolved.put(key,value);
        }
        if (!resolved.keySet().containsAll(values.keySet())) throw invalid("提交了模板未声明的变量");
        var matcher = SLOT.matcher((String)prompt.get("content"));
        var result = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(resolved.get(matcher.group(1))));
            if (result.length() > 16000) throw invalid("渲染结果不能超过 16000 个字符");
        }
        matcher.appendTail(result);
        if (result.length() > 16000 || result.toString().isBlank()) throw invalid("渲染结果不能为空或超过 16000 个字符");
        return result.toString();
    }

    /** 拒绝把复合对象、空值和超长字段强转为模板文本。 */
    private static String text(Object raw, int max, boolean required) {
        if (!required && raw == null) return "";
        if (!(raw instanceof String text) || required && text.isBlank() || text.length() > max || text.contains("\0")) {
            throw invalid("请核对提示词必填字段及长度，上限 " + max + " 个字符");
        }
        return text.strip();
    }

    /** 错误只包含字段说明，不返回原始输入。 */
    private static DenApiException invalid(String reason) {
        return DenApiException.badRequest("invalid_template",reason);
    }
}
