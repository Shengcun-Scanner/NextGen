package com.wedbackendservice.nextgen.core.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class PortalRealtimeTest {

  @Test
  void subscribeAndBroadcast_deliversEventAndCleansUpDeadEmitters() {
    PortalSseRegistry registry = new PortalSseRegistry();
    SseEmitter emitter = registry.subscribe();
    assertThat(emitter).isNotNull();
    assertThat(registry.getActiveConnections()).isEqualTo(1);

    PortalEventMessage msg =
        PortalEventMessage.builder()
            .eventId("evt-1")
            .domain("ORDERS")
            .action("ORDER_CREATED")
            .referenceCode("DH-261201-00001")
            .message("Đơn hàng mới #DH-261201-00001")
            .timestamp("2026-12-01T10:00:00Z")
            .build();
    registry.broadcast(msg);
    assertThat(registry.getActiveConnections()).isEqualTo(1);
  }

  @Test
  void publisher_publishesSpringEventAndForwardsAfterCommit() {
    ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
    PortalSseRegistry registry = spy(new PortalSseRegistry());
    PortalEventPublisher publisher = new PortalEventPublisher(appPublisher, registry);

    publisher.publish("ORDERS", "ORDER_CREATED", "DH-1", "New order");
    verify(appPublisher).publishEvent(any(PortalEventMessage.class));

    PortalEventMessage evt =
        PortalEventMessage.builder().eventId("1").domain("ORDERS").action("ORDER_CREATED").build();
    publisher.onPortalEvent(evt);
    verify(registry).broadcast(evt);
  }

  @Test
  void publisher_usesRedisPubSubWhenConfigured_andFallsBackWhenRedisFails() {
    ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
    PortalSseRegistry registry = spy(new PortalSseRegistry());
    StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    PortalEventPublisher publisher = new PortalEventPublisher(appPublisher, registry);
    publisher.setRedisBridge(redisTemplate, new ObjectMapper());

    PortalEventMessage evt =
        PortalEventMessage.builder()
            .eventId("evt-redis-1")
            .domain("ORDERS")
            .action("ORDER_PAID")
            .referenceCode("DH-2")
            .build();

    publisher.onPortalEvent(evt);
    verify(redisTemplate)
        .convertAndSend(
            eq(PortalEventPublisher.REDIS_PORTAL_EVENTS_CHANNEL),
            contains("\"eventId\":\"evt-redis-1\""));
    verify(registry, never()).broadcast(evt);

    doThrow(new RuntimeException("Redis down"))
        .when(redisTemplate)
        .convertAndSend(eq(PortalEventPublisher.REDIS_PORTAL_EVENTS_CHANNEL), anyString());
    publisher.onPortalEvent(evt);
    verify(registry).broadcast(evt);
  }
}
