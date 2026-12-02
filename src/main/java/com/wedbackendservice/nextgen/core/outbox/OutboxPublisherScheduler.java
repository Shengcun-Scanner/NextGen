package com.wedbackendservice.nextgen.core.outbox;

import com.wedbackendservice.nextgen.core.outbox.entity.OutboxEvent;
import com.wedbackendservice.nextgen.core.outbox.repository.OutboxEventRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxPublisherScheduler {

  private final OutboxEventRepository outboxEventRepository;
  private final KafkaTemplate<String, String> kafkaTemplate;

  @Autowired(required = false)
  private TransactionTemplate transactionTemplate;

  @Scheduled(fixedDelay = 1500)
  public void publishPendingOutboxEvents() {
    Integer released =
        runInTx(
            () -> outboxEventRepository.releaseStaleProcessing(LocalDateTime.now().minusMinutes(2)));
    if (released != null && released > 0) {
      log.warn("[OutboxPublisher] Released {} stale PROCESSING outbox events back to PENDING", released);
    }

    List<OutboxEvent> pendingEvents =
        outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING", PageRequest.of(0, 50));
    if (pendingEvents.isEmpty()) {
      return;
    }

    for (OutboxEvent event : pendingEvents) {
      int claimed = runInTx(() -> outboxEventRepository.claimEventAtomic(event.getId()));
      if (claimed == 0) {
        continue;
      }

      try {
        kafkaTemplate
            .send(event.getTopic(), event.getAggregateId(), event.getPayload())
            .get(5, TimeUnit.SECONDS);

        runInTx(
            () -> {
              event.setStatus("SUCCESS");
              event.setProcessedAt(LocalDateTime.now());
              outboxEventRepository.save(event);
              return null;
            });
        log.info(
            "[OutboxPublisher] Published event ID: {} ({}) to topic: {}",
            event.getId(),
            event.getEventType(),
            event.getTopic());
      } catch (Exception e) {
        int retries = event.getRetryCount() != null ? event.getRetryCount() + 1 : 1;
        String errMsg = e.getMessage();
        String safeErr = errMsg != null && errMsg.length() > 250 ? errMsg.substring(0, 250) : errMsg;
        runInTx(
            () -> {
              event.setRetryCount(retries);
              event.setLastError(safeErr);
              event.setStatus(retries >= 5 ? "FAILED" : "PENDING");
              outboxEventRepository.save(event);
              return null;
            });
        if (retries >= 5) {
          log.error(
              "[OutboxPublisher] Event ID {} failed permanently after {} retries: {}",
              event.getId(),
              retries,
              safeErr);
        } else {
          log.warn(
              "[OutboxPublisher] Event ID {} retry {}/5 failed: {}",
              event.getId(),
              retries,
              safeErr);
        }
      }
    }
  }

  private <T> T runInTx(Supplier<T> action) {
    if (transactionTemplate != null) {
      return transactionTemplate.execute(status -> action.get());
    }
    return action.get();
  }
}
