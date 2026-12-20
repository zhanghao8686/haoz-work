package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.common.exception.DenApiException;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 仅部署侧可配置核准的组织和保留天数，未配置时默认关闭。 */
@Setter
@Component
@ConfigurationProperties("openwork.kb.retention")
public class KbTurnRetention {
    private Map<String, Integer> days = Map.of();

    /** 不接受全局默认值或无限期留存。 */
    int forOrg(String org) {
        int value = days.getOrDefault(org, 0);
        if (value <= 0 || value > 36500) throw new DenApiException(403, "feature_disabled", "请先核准企业留存策略");
        return value;
    }
}
