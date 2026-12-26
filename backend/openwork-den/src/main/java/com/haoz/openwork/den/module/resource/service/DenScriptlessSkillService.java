package com.haoz.openwork.den.module.resource.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.events.NodeEvent;
import org.yaml.snakeyaml.events.ScalarEvent;
import org.yaml.snakeyaml.events.CollectionStartEvent;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 只读取单文件文本，不解析外部文件、注册工具或执行任何步骤。 */
@Service
@RequiredArgsConstructor
public class DenScriptlessSkillService {
    private static final int MAX_BYTES = 64 * 1024;
    private static final Set<String> FIELDS = Set.of("name","description","version","tools");
    private static final Set<String> READ_ONLY_TOOLS = Set.of("kb_search", "knowledge_search");
    private static final Pattern STEPS = Pattern.compile("^\\s*(?:\\d+[.)、]|[-*])\\s+(.+)$");
    private static final Pattern EXECUTABLE = Pattern.compile(
            "(?im)~~~|#{1}!/|<script\\b|\\$\\(|\\b(?:python[23]?|node|bash|zsh|sh|cmd|powershell|pwsh|curl|wget|npm|npx|pip|ssh)\\s+\\S+"
            + "|\\b(?:subprocess|os\\.system|Runtime\\.getRuntime|eval\\s*\\(|exec\\s*\\()"
            + "|(?:scripts|references|assets)[/\\\\]|\\.{1,2}[/\\\\]|\\]\\(|(?:file|https?)://|[A-Za-z]:\\\\|\\.(?:py|sh|ps1|exe|bat|js|zip|tar|gz)\\b");
    private static final Pattern EXTERNAL_FILE = Pattern.compile(
            "(?im)(?:^|[\\s\"'(「【:])(?:~?[/\\\\]|[a-z]:[/\\\\])\\S"
            + "|[/\\\\][^\\s/\\\\]+\\.[a-z][a-z0-9]{0,9}(?![a-z0-9])"
            + "|(?:读取|加载|导入|引用|依赖)\\h*[^\\s,。;:]+\\.(?:md|txt|csv|docx?|xlsx?|json|pdf|ya?ml)(?![a-z0-9])");
    private static final Pattern DECLARATION = Pattern.compile(
            "(?im)^\\h*(?:(?:#{1,6}|\\d+[.)、]|[-*])\\h*)?(?:依赖(?:项)?|(?:外部)?工具|脚本|命令|插件"
            + "|(?:allowed[-_ ])?tools?|requires?|dependencies|scripts?|commands?|run|exec)\\h*[:=]\\h*"
            + "(?!(?:无|无依赖|none|\\[\\])\\h*$)\\S");
    private static final Pattern ACTION = Pattern.compile(
            "(?i)(?:调用|运行|执行|使用|依赖|需要|安装|加载|访问|连接|读取)\\h*"
            + "(?:(?:外部|第三方|本地|未开放|指定|系统|网络|以下|其他)\\h*)?"
            + "(?:工具|脚本|命令|插件|接口|MCP|API|外部文件|外部服务|文件系统)"
            + "|\\b(?:use|call|invoke|run|execute|requires?|install|load|access)\\h+"
            + "(?:(?:an?|the)\\h+)?(?:(?:external|local|third-party)\\h+)?"
            + "(?:tools?|scripts?|commands?|plugins?|apis?|mcp|external files?)\\b"
            + "|(?:调用\\h*|\\b(?:invoke|call)\\h+)(?<tool>[a-z][a-z0-9]*[._:-][a-z0-9_.:-]*[a-z0-9])");
    private static final Pattern NEGATION = Pattern.compile(
            "(?i)(?:不|勿|不要|禁止|避免|不可|不得|不应|不能|不必|无需|无须|不需要|不允许|\\bnot|\\bnever|\\bdon't)\\h*$");
    private final ObjectMapper json;

    /** 导入与提交都检查原文大小、格式、依赖和核对步骤，绝不采信客户端验证标志。 */
    public Map<String,Object> parseAndValidateSkillMarkdown(String raw) {
        if (raw == null || raw.isBlank() || raw.indexOf(0) >= 0 || raw.indexOf('\uFFFD') >= 0
                || !StandardCharsets.UTF_8.newEncoder().canEncode(raw)) throw invalid("请导入有效的 UTF-8 SKILL.md 文本");
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new DenApiException(413,"invalid_skill","SKILL.md 不能超过 64 KiB");
        }
        String text = raw.replaceFirst("^\\uFEFF","").replace("\r\n","\n").strip();
        if (text.contains("\u0060\u0060\u0060") || EXECUTABLE.matcher(text).find()) throw invalid("拒绝可执行脚本、命令和外部路径引用");
        int end = text.indexOf("\n---\n",4);
        if (!text.startsWith("---\n") || end < 0) throw invalid("请用 --- 包围 YAML 名称和用途，并填写核对步骤");
        var meta = parseHeader(text.substring(4,end));
        String body = text.substring(end+5).strip();
        var steps = steps(body);
        if (steps.isEmpty()) throw invalid("请按编号或列表填写核对步骤");
        return Map.of("valid",true, "name",field(meta.get("name"),128), "description",field(meta.get("description"),500),
                "version",meta.containsKey("version") ? field(meta.get("version"),32) : "1.0.0",
                "steps",steps, "body",body, "sourceDigest",TokenHashUtil.sha256Hex(raw));
    }

    /** 在构造 YAML 值之前拒绝显式标签、别名和锚点；安全构造器拒绝重复键。 */
    private Map<?,?> parseHeader(String header) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(4);
        options.setCodePointLimit(MAX_BYTES);
        var yaml = new Yaml(new SafeConstructor(options));
        try {
            for (var event : yaml.parse(new StringReader(header))) {
                if (event instanceof AliasEvent || event instanceof NodeEvent node && node.getAnchor() != null
                        || event instanceof ScalarEvent scalar && scalar.getTag() != null
                        || event instanceof CollectionStartEvent group && group.getTag() != null) {
                    throw invalid("元数据不允许标签、别名或锚点");
                }
            }
            if (!(yaml.load(header) instanceof Map<?,?> fields) || !FIELDS.containsAll(fields.keySet())) {
                throw invalid("只允许 name、description、version 和只读知识工具声明");
            }
            if (fields.containsKey("tools") && (!(fields.get("tools") instanceof List<?> tools)
                    || !READ_ONLY_TOOLS.containsAll(tools))) {
                throw invalid("技能包含未开放或受限工具");
            }
            return fields;
        } catch (YAMLException | NullPointerException ex) {
            throw invalid("请检查 YAML 格式、空字段和重复键");
        }
    }

    /** 保存时只留约定的业务字段，后续不能从正文还原任意 YAML 指令。 */
    Map<String,Object> normalize(Map<String,Object> payload) {
        if (!Set.of("kind","schemaVersion","rawMarkdown","example").containsAll(payload.keySet())
                || !"skill".equals(payload.get("kind")) || !Integer.valueOf(1).equals(payload.get("schemaVersion"))
                || !(payload.get("rawMarkdown") instanceof String raw)) throw invalid("请上传单个 SKILL.md 并重新预览");
        var parsed = parseAndValidateSkillMarkdown(raw);
        if (!(payload.getOrDefault("example","") instanceof String example) || example.length()>2000 || example.indexOf(0)>=0) {
            throw invalid("请核对技能示例，上限 2000 个字符");
        }
        return Map.of("kind","skill","schemaVersion",1,"name",parsed.get("name"),"description",parsed.get("description"),
                "body",parsed.get("body"),"example",example.strip(),"sourceDigest",parsed.get("sourceDigest"));
    }

    /** 只重建经过白名单校验的元数据，使用 JSON 引号保护换行和冒号。 */
    String markdown(Map<String,Object> payload, String version) {
        try {
            return "---\nname: " + json.writeValueAsString(payload.get("name"))
                    + "\ndescription: " + json.writeValueAsString(payload.get("description"))
                    + "\nversion: " + json.writeValueAsString(version) + "\n---\n" + payload.get("body");
        } catch (JsonProcessingException ex) {
            throw invalid("技能元数据无效");
        }
    }

    /** 检查所有说明段和标题，再提取实际核对步骤。旧内容在加载时同样复验。 */
    List<String> steps(String body) {
        validateText(body);
        return body.lines().map(STEPS::matcher).filter(java.util.regex.Matcher::matches)
                .map(m -> m.group(1).strip()).filter(s -> !s.isEmpty()).toList();
    }

    /** 仅用规范化副本检查中英文依赖声明，保留原文。否定词只作用于紧随其后的动作。 */
    private void validateText(String value) {
        String text = Normalizer.normalize(value, Normalizer.Form.NFKC);
        if (text.indexOf('\u0060') >= 0 || EXECUTABLE.matcher(text).find() || EXTERNAL_FILE.matcher(text).find()) {
            throw invalid("拒绝代码、命令和外部文件引用，请只填写文字说明与核对步骤");
        }
        if (DECLARATION.matcher(text).find()) throw invalid("不支持在技能正文中声明工具、脚本或外部依赖");
        var actions = ACTION.matcher(text);
        var negation = NEGATION.matcher(text);
        while (actions.find()) {
            String tool = actions.group("tool");
            if (tool != null && READ_ONLY_TOOLS.contains(tool)) continue;
            if (!negation.region(Math.max(0, actions.start() - 32), actions.start()).find()) {
                throw invalid("技能不得要求执行脚本、调用工具或访问外部依赖");
            }
        }
    }

    /** 未知类型不允许隐式转换为技能字段。 */
    private String field(Object value, int limit) {
        if (!(value instanceof String text) || text.isBlank() || text.length()>limit || text.indexOf(0)>=0
                || text.indexOf('\uFFFD')>=0) {
            throw invalid("请核对 name、description 和 version 的文本内容与长度");
        }
        validateText(text);
        return text.strip();
    }

    /** 不外泄原始正文或解析器异常。 */
    private DenApiException invalid(String message) {
        return DenApiException.badRequest("invalid_skill",message);
    }
}
