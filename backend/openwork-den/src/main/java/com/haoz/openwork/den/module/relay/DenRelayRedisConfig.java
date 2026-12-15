package com.haoz.openwork.den.module.relay;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * WebSocket 中继专属 Redis Pub/Sub 监听容器配置。
 * 订阅下行与上行两个中继通道，支撑多节点部署时的跨节点路由与全集群强退广播。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Configuration
public class DenRelayRedisConfig {

    @Bean(name = "denRelayRedisMessageListenerContainer")
    public RedisMessageListenerContainer denRelayRedisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            DenRelayBrokerService brokerService) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(brokerService, new ChannelTopic(DenRelayBrokerService.CHANNEL_DOWNLINK));
        container.addMessageListener(brokerService, new ChannelTopic(DenRelayBrokerService.CHANNEL_UPLINK));
        return container;
    }
}
