package com.wedbackendservice.nextgen.core.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/** Kết nối Redis Pub/Sub để đồng bộ sự kiện SSE Portal giữa nhiều instance Backend. */
@Slf4j
@Configuration
@ConditionalOnBean(RedisConnectionFactory.class)
public class PortalRealtimeRedisConfig {

  @Bean
  public RedisMessageListenerContainer portalRealtimeRedisListenerContainer(
      RedisConnectionFactory connectionFactory,
      PortalSseRegistry portalSseRegistry,
      ObjectMapper objectMapper) {
    RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    container.setConnectionFactory(connectionFactory);
    container.setErrorHandler(
        err -> log.debug("[PortalRealtimeRedis] Redis listener notice: {}", err.getMessage()));
    MessageListener listener =
        (message, pattern) -> {
          if (message == null || message.getBody() == null) {
            return;
          }
          try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            PortalEventMessage event = objectMapper.readValue(json, PortalEventMessage.class);
            portalSseRegistry.broadcast(event);
          } catch (Exception ex) {
            log.debug(
                "[PortalRealtimeRedis] Không thể parse thông điệp SSE từ Redis: {}",
                ex.getMessage());
          }
        };
    container.addMessageListener(
        listener, new ChannelTopic(PortalEventPublisher.REDIS_PORTAL_EVENTS_CHANNEL));
    return container;
  }
}
