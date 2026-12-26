package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.den.module.kb.service.KbEvidenceVerifier.Sentence;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 只核对明确的住宿标准和必备材料。事实必须来自已授权且可以打开的条款，
 * 技能只决定核对哪些项目，模板、补充说明和模型均不能提供制度标准。
 */
final class KbTravelCheck {
    static final String TERMS = "住宿 每晚 限额 报销 住宿发票 行程单";
    private static final String MONEY = "(?:0|[1-9][0-9]{0,10})(?:\\.[0-9]{1,2})?";
    private static final String DAY = "(\\d{4}-\\d{2}-\\d{2})";
    private static final Pattern LIMIT = Pattern.compile(
            "(?:第\\d+条)?(?:" + DAY + "至" + DAY + "[，,])?([\\p{IsHan}A-Za-z0-9]{1,40}?)"
                    + "住宿费?每晚(?:限额|标准|上限)(?:为|是|不超过|[:：])?(?:人民币)?(" + MONEY + ")元[。.]?");
    private static final Pattern DOCUMENTS = Pattern.compile(
            "(?:第\\d+条)?(?:报销住宿费?|住宿费?报销|报销)(?:时)?(?:必须|须|需要|需)提供"
                    + "((?:住宿发票|行程单)(?:[和及、与](?:住宿发票|行程单))*)[。.]?");
    private final String city;
    private final String date;
    private final String nights;
    private final String amount;
    private final String receipts;
    private final boolean checkAmount;
    private final boolean checkReceipts;

    /** 只为明确选用了住宿核对步骤的请求开启，不改普通知识问答的相关性规则。 */
    static KbTravelCheck from(KbWorkResources.Selection selection) {
        if (selection.skill() == null || !(selection.skill().get("steps") instanceof List<?> steps)) return null;
        String text = steps.toString();
        if (!text.contains("住宿") && !text.contains("差旅")) return null;
        boolean fees = text.matches(".*(限额|标准|差额|超标|超额|上限).*");
        boolean materials = text.matches(".*(票据|发票|行程单|凭证|材料).*");
        return fees || materials ? new KbTravelCheck(selection, fees, materials) : null;
    }

    /** 模板有独立实参。仅选技能时也允许员工按清晰的分项文本输入，歧义不自动消解。 */
    private KbTravelCheck(KbWorkResources.Selection input, boolean fees, boolean materials) {
        checkAmount = fees;
        checkReceipts = materials;
        String place = field(input, "(?:城市|目的地)[:：]?\\s*([\\p{IsHan}a-zA-Z0-9]{1,30})(?=[，,。；;\\s]|$)",
                "城市", "目的地", "city");
        city = normalizeCity(place);
        date = field(input, "(?<![0-9])([0-9]{4}-[0-9]{2}-[0-9]{2})(?![0-9])", "日期", "入住日期", "date");
        nights = field(input, "(?:住|住宿|共|，|,|^)([一二两三四五六七八九]|[1-9][0-9]{0,2})晚",
                "晚数", "住宿晚数", "nights").replaceFirst("晚$", "");
        amount = paidAmount(input);
        receipts = field(input, "(?:票据为|票据[:：]|凭证[:：]|只有|仅有|已提供)([^。；;\\n]+)",
                "票据", "凭证", "已有票据", "receipts");
    }

    /** 只读明确的实付元数，不能将预算、外币、万元或未支付的描述当完成人民币付款。 */
    private static String paidAmount(KbWorkResources.Selection input) {
        if (input.template() == null) {
            return field(input, "(?:^|[，,。；;\\s])实付(?:金额)?[:：]?\\s*(?:人民币)?(" + MONEY + ")\\s*元(?=[，,。；;\\s]|$)");
        }
        String amount = field(input, "", "实付", "实付金额", "金额", "amount");
        String template = input.template().get("content").toString().replaceAll("\\s+", "");
        String label = "(?:^|[，,。；;])(?:实付(?:金额)?|住宿费|金额)[:：]?(?:人民币)?";
        String variable = "\\{\\{(?:实付|实付金额|金额|amount)}}";
        String end = "(?=[，,。；;]|$)";
        if (amount.matches(MONEY) && Pattern.compile(label + variable + "元" + end, Pattern.CASE_INSENSITIVE)
                .matcher(template).find()) return amount;
        if (amount.matches(MONEY + "元") && Pattern.compile(label + variable + end, Pattern.CASE_INSENSITIVE)
                .matcher(template).find()) return amount.substring(0, amount.length() - 1);
        return "";
    }

    /** 与服务端渲染使用同一份变量及默认值，多个别名不择一覆盖。 */
    private static String field(KbWorkResources.Selection input, String pattern, String... names) {
        if (input.template() == null) {
            var match = Pattern.compile(pattern).matcher(input.question());
            if (!match.find()) return "";
            String value = match.group(1).strip();
            return match.find() ? "" : value;
        }
        String value = null;
        if (input.template().get("variables") instanceof List<?> definitions) {
            for (Object item : definitions) {
                if (!(item instanceof Map<?, ?> def) || !(def.get("key") instanceof String key)) continue;
                if (!Set.of(names).contains(key.toLowerCase(Locale.ROOT))) continue;
                if (value != null) return "";
                var supplied = input.values().getOrDefault(key, def.get("defaultValue"));
                value = supplied instanceof String text ? text.strip() : "";
            }
        }
        return value == null ? "" : value;
    }

    /** 城市名整项比对，不能把城市 A 的标准用在城市 AB。 */
    private static String normalizeCity(String value) {
        String city = value.replaceFirst("^城市\\s*", "");
        return city.matches("[\\p{IsHan}A-Za-z0-9]{1,30}") ? city : "";
    }

    /** 检索仅传地点和制度术语，日期、实付和晚数不是原文必须出现的词。 */
    String searchQuery() {
        return city + " " + TERMS;
    }

    /** 只给模型候选范围内的直接条款，重新编号，保留原件、偏移和原文。 */
    List<Sentence> relevant(List<Sentence> candidates) {
        var result = new ArrayList<Sentence>();
        // 仅在找到明确适用标准时排除能证明日期不符的条款，未知日期仍参与冲突检测。
        boolean hasCurrent = candidates.stream().map(this::limit)
                .anyMatch(rule -> rule != null && rule.period() == Period.APPLIES);
        for (var item : candidates) {
            var standard = limit(item);
            if (standard == null && materials(item).isEmpty()) continue;
            if (standard != null && hasCurrent && standard.period() == Period.OUTSIDE) continue;
            result.add(new Sentence(result.size() + 1, item.hit(), item.text(), item.start()));
        }
        return List.copyOf(result);
    }

    /** 仅接受单一人民币金额与明确地点；范围、例外、多个金额均不推定。 */
    private Standard limit(Sentence item) {
        if (!checkAmount || city.isEmpty()) return null;
        var match = LIMIT.matcher(item.text().replaceAll("\\s+", ""));
        if (!match.matches() || !city.equals(normalizeCity(match.group(3)))) return null;
        return new Standard(new BigDecimal(match.group(4)), period(match.group(1), match.group(2)));
    }

    private enum Period { APPLIES, OUTSIDE, UNKNOWN }

    /** 适用区间与金额必须来自同一条可打开的原文，不从文件名推断日期。 */
    private record Standard(BigDecimal maximum, Period period) {}

    /** 以入住当天的自然日判断，起止日都计入。倒置日期与格式不明都不能证明条款过期。 */
    private Period period(String start, String end) {
        if (start == null || end == null) return Period.UNKNOWN;
        try {
            LocalDate from = LocalDate.parse(start), until = LocalDate.parse(end), stay = LocalDate.parse(date);
            if (until.isBefore(from)) return Period.UNKNOWN;
            return stay.isBefore(from) || stay.isAfter(until) ? Period.OUTSIDE : Period.APPLIES;
        } catch (DateTimeParseException invalid) {
            return Period.UNKNOWN;
        }
    }

    /** 仅对明确「须提供」的并列清单核对，不将或选、豁免和否定当成必需。 */
    private Set<String> materials(Sentence item) {
        if (!checkReceipts) return Set.of();
        var match = DOCUMENTS.matcher(item.text().replaceAll("\\s+", ""));
        return match.matches() ? new LinkedHashSet<>(List.of(match.group(1).split("[和及、与]"))) : Set.of();
    }

    /** 同一地点在标准、上限等不同措辞下存在冲突时，也必须给出两条原文供复核。 */
    List<Sentence> conflict(List<Sentence> candidates) {
        var fees = candidates.stream().filter(item -> limit(item) != null).toList();
        if (fees.stream().map(this::limit).map(Standard::maximum).map(BigDecimal::stripTrailingZeros).distinct().count() > 1) return fees;
        return List.of();
    }

    /** 引用号取最终核验顺序，不能使用模型的候选号。本方法只在原文校验成功后调用。 */
    List<Map<String, Object>> checks(List<Sentence> verified) {
        var result = new ArrayList<Map<String, Object>>();
        boolean feeFound = false;
        var seen = new LinkedHashSet<String>();
        for (int index = 0; index < verified.size(); index++) {
            var item = verified.get(index);
            Standard standard = limit(item);
            if (standard != null && !feeFound) {
                result.add(Map.of("text", feeText(standard), "citationNumbers", List.of(index + 1)));
                feeFound = true;
            }
            for (var name : materials(item)) {
                if (seen.add(name)) result.add(Map.of("text", receiptText(name), "citationNumbers", List.of(index + 1)));
            }
        }
        if (checkAmount && !feeFound) result.add(Map.of("text", "缺少可核实的同城每晚限额，请确认城市及制度。", "citationNumbers", List.of()));
        if (checkReceipts && seen.isEmpty()) result.add(Map.of("text", "未核实必备票据条款，请向制度负责人确认。", "citationNumbers", List.of()));
        return result;
    }

    /** 缺少单晚实付时不均摊，金额始终使用十进制，结果仅供核对。 */
    private String feeText(Standard clause) {
        BigDecimal maximum = clause.maximum();
        String standard = "住宿每晚限额 " + money(maximum) + " 元。";
        try {
            LocalDate.parse(date);
        } catch (DateTimeParseException invalid) {
            return standard + "请补充有效入住日期后再核对。";
        }
        if (clause.period() != Period.APPLIES) return "未能核实入住当日适用的标准，请确认条款适用日期。";
        if (!Set.of("1", "一").contains(nights)) return standard + "请确认晚数并提供逐晚实付明细，不能按合计均摊。";
        if (!amount.matches(MONEY)) return standard + "请提供一晚实付人民币金额，以元为单位，精确到分。";
        BigDecimal paid = new BigDecimal(amount);
        BigDecimal difference = paid.subtract(maximum);
        return standard + "实付 " + money(paid) + " 元，"
                + (difference.signum() > 0 ? "超出 " + money(difference) + " 元。" : "未超出每晚限额。");
    }

    /** 除去小数尾零但不使用科学计数法。 */
    private static String money(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** 只从明确的已有或缺失清单识别票据，无法解释或自相矛盾的描述交还员工确认。 */
    private String receiptText(String name) {
        var have = new LinkedHashSet<String>();
        var missing = new LinkedHashSet<String>();
        String unclear = "请确认是否已提供" + name + "。";
        String value = receipts.replaceAll("\\s+", "");
        if (Set.of("没有票据", "无", "无票据", "均未提供").contains(value)) return "缺少" + name + "。";
        for (String part : value.split("[，,；;]")) {
            boolean negative = part.matches("^(未提供|没有|缺少|未带|缺|无).*");
            String items = part.replaceFirst("^(未提供|没有|缺少|未带|缺|无|仅有|只有|仅|已提供|有)", "");
            for (String token : items.split("[和与、及]")) {
                if (!Set.of("住宿发票", "发票", "行程单").contains(token)) return unclear;
                (negative ? missing : have).add(token);
            }
        }
        if (have.contains(name)) return missing.contains(name) ? unclear : "已提供" + name + "。";
        if (missing.contains(name)) return "缺少" + name + "。";
        if (have.isEmpty() || name.equals("住宿发票") && have.contains("发票")) return unclear;
        return "缺少" + name + "。";
    }
}
