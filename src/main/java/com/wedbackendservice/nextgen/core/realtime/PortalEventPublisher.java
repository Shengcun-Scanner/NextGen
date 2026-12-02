package com.wedbackendservice.nextgen.core.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class PortalEventPublisher {

  public static final String REDIS_PORTAL_EVENTS_CHANNEL = "nextgen:portal:events";

  private final ApplicationEventPublisher applicationEventPublisher;
  private final PortalSseRegistry portalSseRegistry;

  @Autowired(required = false)
  private StringRedisTemplate stringRedisTemplate;

  @Autowired(required = false)
  private ObjectMapper objectMapper;

  void setRedisBridge(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
    this.stringRedisTemplate = stringRedisTemplate;
    this.objectMapper = objectMapper;
  }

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
    if (event == null) {
      return;
    }
    if (stringRedisTemplate != null && objectMapper != null) {
      try {
        stringRedisTemplate.convertAndSend(
            REDIS_PORTAL_EVENTS_CHANNEL, objectMapper.writeValueAsString(event));
        return;
      } catch (Exception ex) {
        log.debug(
            "[PortalEventPublisher] Redis Pub/Sub không khả dụng, fallback broadcast nội bộ: {}",
            ex.getMessage());
      }
    }
    portalSseRegistry.broadcast(event);
  }
}
