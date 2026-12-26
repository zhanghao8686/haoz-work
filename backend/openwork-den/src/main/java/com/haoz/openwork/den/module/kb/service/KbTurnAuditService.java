package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.kb.dao.KbTurnDao;
import com.haoz.openwork.den.module.kb.domain.entity.KbTurnEntity;
import com.haoz.openwork.gateway.api.GatewayUsageFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 审计仅选取运行元数据，不读取密文、不依赖解密服务。
 * @author haoz
 * @date 2026-12-20
 */
@Service
@RequiredArgsConstructor
public class KbTurnAuditService {
    private final KbTurnDao turns;
    private final GatewayUsageFacade usage;
    private final ObjectMapper json;

    /** 原授权和版本用于复核；每次实际请求只能由另有用量权限的人查看。 */
    public Map<String, Object> inspect(String org, String id, boolean usageAllowed) {
        var row = turns.selectOne(new LambdaQueryWrapper<KbTurnEntity>()
                .select(KbTurnEntity::getId, KbTurnEntity::getUserId, KbTurnEntity::getState,
                        KbTurnEntity::getOutcome, KbTurnEntity::getReasonCode, KbTurnEntity::getBindingsJson)
                .eq(KbTurnEntity::getOrganizationId, org).eq(KbTurnEntity::getId, id)
                .apply("expires_at > now() AND state <> 'purged'"));
        if (row == null) throw DenApiException.notFound("记录不可用");
        try {
            var meta = json.readTree(row.getBindingsJson());
            var data = new LinkedHashMap<String, Object>();
            data.put("turnId", id);
            data.put("requestId", meta.path("requestId").asText());
            data.put("state", row.getState());
            data.put("outcome", row.getOutcome());
            data.put("reason", row.getReasonCode());
            data.put("revoked", meta.has("revokedAt"));
            var grants = json.createArrayNode();
            for (var grant : meta.path("grants")) {
                var current = grants.addObject().put("id", grant.path("id").asText()).put("revision", grant.path("revision").asText());
                var sources = current.putArray("sources");
                for (var source : grant.path("sources")) {
                    if (Set.of("user","all_members","role:owner","role:admin","role:member").contains(source.asText())) {
                        sources.add(source.asText());
                    }
                }
                var versions = new TreeSet<String>();
                for (var anchor : meta.path("anchors")) {
                    if (anchor.path("kbId").equals(grant.path("id"))) versions.add(anchor.path("sourceVersion").asText());
                }
                current.set("versions", json.valueToTree(versions));
            }
            data.put("grants", grants);
            var selected = json.createArrayNode();
            for (var item : meta.path("resources")) {
                selected.addObject().put("kind", item.path("kind").asText()).put("id", item.path("id").asText())
                        .put("revision", item.path("revision").asText()).put("version", item.path("version").asText());
            }
            data.put("resources", selected);
            if (usageAllowed) data.put("attempts", usage.turnAttempts(org, row.getUserId(), id));
            return data;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            throw DenApiException.notFound("记录不可用");
        }
    }
}
