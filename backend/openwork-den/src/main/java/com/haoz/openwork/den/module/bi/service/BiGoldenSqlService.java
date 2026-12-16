package com.haoz.openwork.den.module.bi.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.bi.dao.BiDatasourceDao;
import com.haoz.openwork.den.module.bi.dao.BiGoldenSqlDao;
import com.haoz.openwork.den.module.bi.domain.entity.BiDatasourceEntity;
import com.haoz.openwork.den.module.bi.domain.entity.BiGoldenSqlEntity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * ChatBI 黄金 SQL 示例库服务（Few-Shot RAG 闭环）：
 * 1. 所有入库/修改的 SQL 强制过 BiSqlGuardrail 只读 + 白名单 + 绝密列护栏；
 * 2. 问数时基于 PostgreSQL pg_trgm + 中文 2-gram 重合度自动召回 Top-3 注入 Prompt 并累加命中次数。
 *
 * @author haoz
 * @date 2026-12-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BiGoldenSqlService {

    private final BiGoldenSqlDao goldenSqlDao;
    private final BiDatasourceDao datasourceDao;
    private final BiSqlGuardrail sqlGuardrail;
    private final ObjectMapper objectMapper;

    /**
     * 查询指定数据源下的黄金 SQL 列表。
     */
    public List<Map<String, Object>> listGoldenSql(String organizationId, Long datasourceId, String keyword) {
        requireDatasourceInOrg(organizationId, datasourceId);
        LambdaQueryWrapper<BiGoldenSqlEntity> qw = new LambdaQueryWrapper<BiGoldenSqlEntity>()
                .eq(BiGoldenSqlEntity::getOrganizationId, organizationId)
                .eq(BiGoldenSqlEntity::getDatasourceId, datasourceId)
                .apply("deleted_flag = FALSE")
                .orderByDesc(BiGoldenSqlEntity::getUseCount)
                .orderByDesc(BiGoldenSqlEntity::getId);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(BiGoldenSqlEntity::getQuestion, kw)
                    .or().like(BiGoldenSqlEntity::getDescription, kw)
                    .or().like(BiGoldenSqlEntity::getSqlText, kw));
        }
        return goldenSqlDao.selectList(qw).stream().map(this::toVo).toList();
    }

    /**
     * 新增或从问数卡片一键收藏黄金 SQL（强制过只读/白名单/绝密列护栏校验）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createGoldenSql(
            String organizationId, Long datasourceId, Map<String, Object> body, String actorId, String actorName) {
        BiDatasourceEntity ds = requireDatasourceInOrg(organizationId, datasourceId);
        String question = trimToNull(asString(body.get("question")));
        String rawSql = trimToNull(asString(body.get("sqlText")));
        if (!StringUtils.hasText(rawSql)) {
            rawSql = trimToNull(asString(body.get("sql")));
        }
        if (!StringUtils.hasText(question)) {
            throw DenApiException.badRequest("empty_question", "典型业务问题不能为空");
        }
        if (!StringUtils.hasText(rawSql)) {
            throw DenApiException.badRequest("empty_sql", "标准 SQL 不能为空");
        }
        List<String> allowedTables = parseStringList(ds.getAllowedTablesJson());
        String safeSql = sqlGuardrail.validateAndEnforceLimit(rawSql, BiSqlGuardrail.DEFAULT_MAX_ROWS, allowedTables);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        BiGoldenSqlEntity entity = new BiGoldenSqlEntity();
        entity.setOrganizationId(organizationId);
        entity.setDatasourceId(datasourceId);
        entity.setQuestion(question.length() > 500 ? question.substring(0, 500) : question);
        entity.setSqlText(safeSql);
        entity.setDescription(trimToNull(asString(body.get("description"))));
        entity.setTagsJson(serializeTags(body.get("tags")));
        entity.setUseCount(0);
        entity.setEnabled(body.get("enabled") == null || Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        entity.setCreateUserId(actorId);
        entity.setCreateUserName(actorName);
        entity.setCreateTime(now);
        entity.setUpdateUserId(actorId);
        entity.setUpdateUserName(actorName);
        entity.setUpdateTime(now);
        entity.setDeletedFlag(false);
        goldenSqlDao.insert(entity);
        return toVo(entity);
    }

    /**
     * 更新黄金 SQL（修改 SQL 时再次过护栏校验）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateGoldenSql(
            String organizationId, Long id, Map<String, Object> body, String actorId, String actorName) {
        BiGoldenSqlEntity existing = requireGoldenSqlInOrg(organizationId, id);
        BiDatasourceEntity ds = requireDatasourceInOrg(organizationId, existing.getDatasourceId());
        List<String> allowedTables = parseStringList(ds.getAllowedTablesJson());

        String nextQuestion = body.containsKey("question") ? trimToNull(asString(body.get("question"))) : existing.getQuestion();
        if (!StringUtils.hasText(nextQuestion)) {
            throw DenApiException.badRequest("empty_question", "典型业务问题不能为空");
        }
        String nextSql = existing.getSqlText();
        if (body.containsKey("sqlText") || body.containsKey("sql")) {
            String candidateSql = trimToNull(asString(body.containsKey("sqlText") ? body.get("sqlText") : body.get("sql")));
            if (!StringUtils.hasText(candidateSql)) {
                throw DenApiException.badRequest("empty_sql", "标准 SQL 不能为空");
            }
            nextSql = sqlGuardrail.validateAndEnforceLimit(candidateSql, BiSqlGuardrail.DEFAULT_MAX_ROWS, allowedTables);
        }

        existing.setQuestion(nextQuestion.length() > 500 ? nextQuestion.substring(0, 500) : nextQuestion);
        existing.setSqlText(nextSql);
        if (body.containsKey("description")) {
            existing.setDescription(trimToNull(asString(body.get("description"))));
        }
        if (body.containsKey("tags")) {
            existing.setTagsJson(serializeTags(body.get("tags")));
        }
        if (body.containsKey("enabled") && body.get("enabled") != null) {
            existing.setEnabled(Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        }
        existing.setUpdateUserId(actorId);
        existing.setUpdateUserName(actorName);
        existing.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        goldenSqlDao.updateById(existing);
        return toVo(existing);
    }

    /**
     * 软删除黄金 SQL。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteGoldenSql(String organizationId, Long id, String actorId, String actorName) {
        requireGoldenSqlInOrg(organizationId, id);
        goldenSqlDao.update(null, new LambdaUpdateWrapper<BiGoldenSqlEntity>()
                .eq(BiGoldenSqlEntity::getId, id)
                .eq(BiGoldenSqlEntity::getOrganizationId, organizationId)
                .setSql("deleted_flag = TRUE, enabled = FALSE")
                .set(BiGoldenSqlEntity::getUpdateUserId, actorId)
                .set(BiGoldenSqlEntity::getUpdateUserName, actorName)
                .set(BiGoldenSqlEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
    }

    /**
     * 为自然语言问数召回最相似的 Top-K 黄金 SQL 示例（零额外模型依赖：pg_trgm 候选 + 中文 2-gram 重排），并累加命中计数。
     */
    public List<Map<String, Object>> recallTopExamples(String organizationId, Long datasourceId, String question, int topK) {
        if (!StringUtils.hasText(question)) {
            return List.of();
        }
        int k = Math.max(1, Math.min(5, topK));
        List<BiGoldenSqlEntity> candidates = goldenSqlDao.searchSimilarGoldenSql(organizationId, datasourceId, question.trim(), 15);
        if (candidates.isEmpty()) {
            return List.of();
        }
        Set<String> queryTokens = extractBigramsAndWords(question);
        List<ScoredGolden> scored = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            BiGoldenSqlEntity item = candidates.get(i);
            double overlap = computeOverlapScore(queryTokens, extractBigramsAndWords(item.getQuestion() + " " + (item.getDescription() != null ? item.getDescription() : "")));
            // 结合数据库 pg_trgm 排序位置分与中文 2-gram 重合分
            double trgmRankBonus = 1.0 / (i + 2.0);
            double finalScore = overlap * 0.8 + (overlap > 0 ? trgmRankBonus * 0.2 : 0.0);
            if (finalScore >= 0.08) {
                scored.add(new ScoredGolden(item, finalScore));
            }
        }
        scored.sort(Comparator.comparingDouble(ScoredGolden::score).reversed());
        List<ScoredGolden> top = scored.stream().limit(k).toList();
        if (top.isEmpty()) {
            return List.of();
        }
        List<Long> matchedIds = top.stream().map(s -> s.entity().getId()).toList();
        try {
            goldenSqlDao.incrementUseCount(matchedIds);
        } catch (Exception ex) {
            log.warn("Failed to increment golden sql use_count: {}", ex.getMessage());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (ScoredGolden sg : top) {
            Map<String, Object> vo = toVo(sg.entity());
            vo.put("score", Math.round(sg.score() * 1000.0) / 1000.0);
            result.add(vo);
        }
        return result;
    }

    /**
     * 统计指定数据源已启用的黄金 SQL 数量。
     */
    public long countEnabled(String organizationId, Long datasourceId) {
        Long cnt = goldenSqlDao.selectCount(new LambdaQueryWrapper<BiGoldenSqlEntity>()
                .eq(BiGoldenSqlEntity::getOrganizationId, organizationId)
                .eq(BiGoldenSqlEntity::getDatasourceId, datasourceId)
                .apply("deleted_flag = FALSE AND enabled = TRUE"));
        return cnt == null ? 0L : cnt;
    }

    private Set<String> extractBigramsAndWords(String text) {
        Set<String> tokens = new HashSet<>();
        if (!StringUtils.hasText(text)) {
            return tokens;
        }
        String norm = text.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}\\s]+", " ").trim();
        // 提取英文/数字词
        for (String w : norm.split(" ")) {
            if (w.length() >= 2 && w.matches("[a-z0-9_]+")) {
                tokens.add(w);
            }
        }
        // 提取中文字符滑动 2-gram
        StringBuilder han = new StringBuilder();
        for (int i = 0; i < norm.length(); i++) {
            char ch = norm.charAt(i);
            if (Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN) {
                han.append(ch);
            } else if (!han.isEmpty()) {
                addBigrams(han.toString(), tokens);
                han.setLength(0);
            }
        }
        if (!han.isEmpty()) {
            addBigrams(han.toString(), tokens);
        }
        return tokens;
    }

    private void addBigrams(String s, Set<String> out) {
        if (s.length() == 1) {
            out.add(s);
            return;
        }
        for (int i = 0; i < s.length() - 1; i++) {
            out.add(s.substring(i, i + 2));
        }
    }

    private double computeOverlapScore(Set<String> queryTokens, Set<String> docTokens) {
        if (queryTokens.isEmpty() || docTokens.isEmpty()) {
            return 0.0;
        }
        int hit = 0;
        for (String t : queryTokens) {
            if (docTokens.contains(t)) {
                hit++;
            }
        }
        return (double) hit / Math.max(1, Math.min(queryTokens.size(), 12));
    }

    private BiDatasourceEntity requireDatasourceInOrg(String organizationId, Long dsId) {
        BiDatasourceEntity ds = datasourceDao.selectById(dsId);
        if (ds == null || Boolean.TRUE.equals(ds.getDeletedFlag()) || !organizationId.equals(ds.getOrganizationId())) {
            throw DenApiException.notFound("数据源不存在");
        }
        return ds;
    }

    private BiGoldenSqlEntity requireGoldenSqlInOrg(String organizationId, Long id) {
        BiGoldenSqlEntity entity = goldenSqlDao.selectById(id);
        if (entity == null || Boolean.TRUE.equals(entity.getDeletedFlag()) || !organizationId.equals(entity.getOrganizationId())) {
            throw DenApiException.notFound("黄金 SQL 记录不存在");
        }
        return entity;
    }

    private Map<String, Object> toVo(BiGoldenSqlEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", String.valueOf(e.getId()));
        m.put("datasourceId", String.valueOf(e.getDatasourceId()));
        m.put("question", e.getQuestion());
        m.put("sqlText", e.getSqlText());
        m.put("description", e.getDescription());
        m.put("tags", parseStringList(e.getTagsJson()));
        m.put("useCount", e.getUseCount() == null ? 0 : e.getUseCount());
        m.put("enabled", Boolean.TRUE.equals(e.getEnabled()));
        m.put("createUserName", e.getCreateUserName());
        m.put("updateTime", e.getUpdateTime() != null ? e.getUpdateTime().toInstant().toString() : null);
        return m;
    }

    private String serializeTags(Object raw) {
        List<String> tags = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                String t = trimToNull(asString(o));
                if (t != null && !tags.contains(t)) {
                    tags.add(t);
                }
            }
        } else if (raw instanceof String s && StringUtils.hasText(s)) {
            for (String part : s.split("[,，]")) {
                String t = trimToNull(part);
                if (t != null && !tags.contains(t)) {
                    tags.add(t);
                }
            }
        }
        try {
            return objectMapper.writeValueAsString(tags);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private String trimToNull(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }

    private record ScoredGolden(BiGoldenSqlEntity entity, double score) {}
}
