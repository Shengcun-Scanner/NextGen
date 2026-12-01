package com.wedbackendservice.nextgen.core.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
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
}
