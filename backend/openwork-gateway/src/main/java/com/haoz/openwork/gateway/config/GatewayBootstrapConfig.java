package com.haoz.openwork.gateway.config;

import com.haoz.openwork.gateway.api.GatewayKeyFacade;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 网关模块基础装配（T5/T6 实现真实 Bean 后自动替换默认空实现）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Configuration
public class GatewayBootstrapConfig {

    @Bean
    @ConditionalOnMissingBean(GatewayKeyFacade.class)
    public GatewayKeyFacade noopGatewayKeyFacade() {
        return (organizationId, userId) -> 0;
    }
}
