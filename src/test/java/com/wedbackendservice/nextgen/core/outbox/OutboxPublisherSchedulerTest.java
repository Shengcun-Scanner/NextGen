package com.wedbackendservice.nextgen.core.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.outbox.entity.OutboxEvent;
import com.wedbackendservice.nextgen.core.outbox.repository.OutboxEventRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherSchedulerTest {

  @Mock private OutboxEventRepository outboxEventRepository;
  @Mock private KafkaTemplate<String, String> kafkaTemplate;

  @InjectMocks private OutboxPublisherScheduler scheduler;

  @Test
  void skipsKafkaSendWhenAlreadyClaimedByAnotherInstance() {
    OutboxEvent evt =
        OutboxEvent.builder()
            .id(1L)
            .topic("order-topic")
            .aggregateId("DH-1")
            .payload("{}")
            .status("PENDING")
            .retryCount(0)
            .build();
    when(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING", PageRequest.of(0, 50)))
        .thenReturn(List.of(evt));
    when(outboxEventRepository.claimEventAtomic(1L)).thenReturn(0);

    scheduler.publishPendingOutboxEvents();

    verify(kafkaTemplate, never()).send(any(), any(), any());
    verify(outboxEventRepository, never()).save(any());
  }

  @Test
  void claimsPublishesAndMarksSuccess() {
    OutboxEvent evt =
        OutboxEvent.builder()
            .id(2L)
            .topic("order-topic")
            .aggregateId("DH-2")
            .eventType("OrderCreated")
            .payload("{}")
            .status("PENDING")
            .retryCount(0)
            .build();
    when(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING", PageRequest.of(0, 50)))
        .thenReturn(List.of(evt));
    when(outboxEventRepository.claimEventAtomic(2L)).thenReturn(1);
    when(kafkaTemplate.send("order-topic", "DH-2", "{}"))
        .thenReturn(CompletableFuture.completedFuture(null));

    scheduler.publishPendingOutboxEvents();

    assertThat(evt.getStatus()).isEqualTo("SUCCESS");
    assertThat(evt.getProcessedAt()).isNotNull();
    verify(outboxEventRepository).save(evt);
  }

  @Test
  void marksPendingBeforeMaxRetriesAndFailedOnFifthRetry() {
    OutboxEvent evt1 =
        OutboxEvent.builder()
            .id(3L)
            .topic("order-topic")
            .aggregateId("DH-3")
            .payload("{}")
            .status("PENDING")
            .retryCount(1)
            .build();
    OutboxEvent evt2 =
        OutboxEvent.builder()
            .id(4L)
            .topic("order-topic")
            .aggregateId("DH-4")
            .payload("{}")
            .status("PENDING")
            .retryCount(4)
            .build();
    when(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING", PageRequest.of(0, 50)))
        .thenReturn(List.of(evt1, evt2));
    when(outboxEventRepository.claimEventAtomic(3L)).thenReturn(1);
    when(outboxEventRepository.claimEventAtomic(4L)).thenReturn(1);
    when(kafkaTemplate.send(eq("order-topic"), any(), eq("{}")))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Kafka unavailable")));

    scheduler.publishPendingOutboxEvents();

    assertThat(evt1.getRetryCount()).isEqualTo(2);
    assertThat(evt1.getStatus()).isEqualTo("PENDING");
    assertThat(evt2.getRetryCount()).isEqualTo(5);
    assertThat(evt2.getStatus()).isEqualTo("FAILED");
    verify(outboxEventRepository, times(2)).save(any());
  }

  @Test
  void releasesStaleProcessingEventsBeforeFetchingPending() {
    when(outboxEventRepository.releaseStaleProcessing(any(LocalDateTime.class))).thenReturn(2);
    when(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING", PageRequest.of(0, 50)))
        .thenReturn(List.of());

    scheduler.publishPendingOutboxEvents();

    InOrder inOrder = inOrder(outboxEventRepository);
    inOrder.verify(outboxEventRepository).releaseStaleProcessing(any(LocalDateTime.class));
    inOrder
        .verify(outboxEventRepository)
        .findByStatusOrderByCreatedAtAsc("PENDING", PageRequest.of(0, 50));
    verifyNoInteractions(kafkaTemplate);
  }
}
