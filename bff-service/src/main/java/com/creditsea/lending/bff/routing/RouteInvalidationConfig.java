package com.creditsea.lending.bff.routing;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/** Subscribes this BFF instance to route-invalidation messages published by any instance. */
@Configuration
public class RouteInvalidationConfig {

    @Bean
    RedisMessageListenerContainer routeInvalidationListener(RedisConnectionFactory connections, RouteTableProvider provider) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.addMessageListener(provider, new ChannelTopic(RouteTableProvider.INVALIDATION_CHANNEL));
        return container;
    }
}
