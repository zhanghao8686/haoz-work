package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.gateway.api.GatewayInferenceFacade.Purpose;
import com.haoz.openwork.gateway.api.GatewayInferenceFacade.Target;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/** 由部署方单独核准，不放在会下发给客户端的组织开关中。默认不外发。 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "openwork.kb.inference")
public class KbInferencePolicy {
    private List<Rule> rules = List.of();

    public record Rule(String org, Set<Long> kbIds, String dataClass, Purpose purpose, String providerId,
                       String alias, String model, String baseUrl, String backupFor, String ingestionUserId,
                       Set<String> adminIds) {
        /** 多库调用须由同一规则覆盖。纯文本须显式核准空库集合，不能借用任一库的路由。 */
        boolean covers(KbEmbeddingClient.Context context, Purpose requested) {
            return purpose == requested && context.org().equals(org) && "knowledge".equals(dataClass)
                    && kbIds != null && (context.kbIds().isEmpty()
                        ? requested == Purpose.ANSWER && kbIds.isEmpty()
                        : kbIds.containsAll(context.kbIds()))
                    && StringUtils.hasText(providerId) && StringUtils.hasText(alias)
                    && StringUtils.hasText(model) && StringUtils.hasText(baseUrl)
                    && (!context.admin() || adminIds != null && adminIds.contains(context.user()));
        }

        /** 只传获批的路由信息，网关另查实时目录。 */
        Target target() {
            return new Target(providerId, alias, model, baseUrl);
        }
    }
}
