package com.wedbackendservice.nextgen.core.realtime;

import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class PortalEventPublisher {

  private final ApplicationEventPublisher applicationEventPublisher;
  private final PortalSseRegistry portalSseRegistry;

  public void publish(String domain, String action, String referenceCode, String message) {
    try {
      PortalEventMessage payload =
          PortalEventMessage.builder()
              .eventId(UUID.randomUUID().toString())
              .domain(domain)
              .action(action)
              .referenceCode(referenceCode)
              .message(message)
              .timestamp(Instant.now().toString())
              .build();
      applicationEventPublisher.publishEvent(payload);
    } catch (Exception ex) {
      log.debug("[PortalEventPublisher] Không thể phát sự kiện Portal: {}", ex.getMessage());
    }
  }

  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPortalEvent(PortalEventMessage event) {
    portalSseRegistry.broadcast(event);
  }
}
