package com.wedbackendservice.nextgen.core.listener.saga;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedbackendservice.nextgen.core.event.saga.KafkaTopics;
import com.wedbackendservice.nextgen.core.event.saga.OrderCreatedEvent;
import com.wedbackendservice.nextgen.core.event.saga.ReleaseStockEvent;
import com.wedbackendservice.nextgen.core.event.saga.StockReleasedEvent;
import com.wedbackendservice.nextgen.core.event.saga.StockReservedEvent;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.module.inventory.service.InventoryService;
import com.wedbackendservice.nextgen.module.notification.service.InboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class InventorySagaListener {

  private final InventoryService inventoryService;
  private final OutboxService outboxService;
  private final InboxService inboxService;
  private final ObjectMapper objectMapper;

  /**
   * Bước 4-6: Nhận ReserveStock (OrderCreated) -> Giữ hàng nguyên tử -> Bắn StockReserved /
   * StockReservationFailed
   */
  @KafkaListener(topics = KafkaTopics.ORDER_CREATED, groupId = "nextgen-inventory-saga")
  @Transactional
  public void handleOrderCreated(String payload) {
    OrderCreatedEvent event;
    try {
      event = objectMapper.readValue(payload, OrderCreatedEvent.class);
    } catch (JsonProcessingException e) {
      log.error("[InventorySaga] Lỗi parse JSON OrderCreated: {}", e.getMessage(), e);
      return;
    }
    String consumerGroup = "nextgen-inventory-saga";

      if (inboxService.isAlreadyProcessed(event.getEventId(), consumerGroup)) {
        log.info("[InventorySaga] Event {} already processed, skipping", event.getEventId());
        return;
      }

      if (event.isSyncCompleted()) {
        log.info(
            "[InventorySaga] Sync critical path already handled order #{}, skipping redundant"
                + " reservation",
            event.getOrderCode());
        inboxService.markAsProcessed(
            event.getEventId(), consumerGroup, "OrderCreatedSync", event.getOrderCode());
        return;
      }

      boolean isTransfer =
          "BANK_TRANSFER".equalsIgnoreCase(event.getPaymentMethod())
              || "SIMULATED_TRANSFER".equalsIgnoreCase(event.getPaymentMethod());
      int holdMins =
          event.getHoldMinutes() != null ? event.getHoldMinutes() : (isTransfer ? 30 : 0);

      log.info(
          "[InventorySaga] Received async fallback OrderCreated for order #{} (hold={}m):"
              + " reserving stock",
          event.getOrderCode(),
          holdMins);

      boolean reserved =
          inventoryService.reserveStockForOrder(event.getOrderId(), event.getItems(), holdMins);

      if (!reserved) {
        log.warn("[InventorySaga] Stock reservation failed for order #{}", event.getOrderCode());
        StockReservedEvent reservedEvent =
            StockReservedEvent.builder()
                .correlationId(event.getCorrelationId())
                .orderId(event.getOrderId())
                .orderCode(event.getOrderCode())
                .userId(event.getUserId())
                .paymentMethod(event.getPaymentMethod())
                .totalAmount(event.getTotalAmount())
                .success(false)
                .buyNow(event.isBuyNow())
                .message("Không đủ số lượng khả dụng trong kho hoặc đơn hàng không hợp lệ!")
                .items(event.getItems())
                .build();

        outboxService.saveEvent(
            "INVENTORY",
            event.getOrderCode(),
            "StockReservationFailed",
            KafkaTopics.STOCK_RESERVED,
            reservedEvent);

        inboxService.markAsProcessed(
            event.getEventId(), consumerGroup, "OrderCreated", event.getOrderCode());
        return;
      }

      log.info("[InventorySaga] Successfully reserved stock for order #{}", event.getOrderCode());
      StockReservedEvent reservedEvent =
          StockReservedEvent.builder()
              .correlationId(event.getCorrelationId())
              .orderId(event.getOrderId())
              .orderCode(event.getOrderCode())
              .userId(event.getUserId())
              .paymentMethod(event.getPaymentMethod())
              .totalAmount(event.getTotalAmount())
              .success(true)
              .buyNow(event.isBuyNow())
              .message("Giữ chỗ tồn kho thành công")
              .items(event.getItems())
              .build();

      outboxService.saveEvent(
          "INVENTORY",
          event.getOrderCode(),
          "StockReserved",
          KafkaTopics.STOCK_RESERVED,
          reservedEvent);

      inboxService.markAsProcessed(
          event.getEventId(), consumerGroup, "OrderCreated", event.getOrderCode());
  }

  /** Bước 15-17: Nhận ReleaseStock -> Hoàn tồn kho -> Bắn StockReleased */
  @KafkaListener(topics = KafkaTopics.RELEASE_STOCK, groupId = "nextgen-inventory-compensate")
  @Transactional
  public void handleReleaseStock(String payload) {
    ReleaseStockEvent event;
    try {
      event = objectMapper.readValue(payload, ReleaseStockEvent.class);
    } catch (JsonProcessingException e) {
      log.error("[InventorySaga] Lỗi parse JSON ReleaseStock: {}", e.getMessage(), e);
      return;
    }
    String consumerGroup = "nextgen-inventory-compensate";

      if (inboxService.isAlreadyProcessed(event.getEventId(), consumerGroup)) {
        log.info(
            "[InventorySaga] Event {} already processed, skipping release", event.getEventId());
        return;
      }

      log.info(
          "[InventorySaga] Received ReleaseStock for order #{}, reason: {}",
          event.getOrderCode(),
          event.getReason());

      inventoryService.releaseStockForOrder(event.getOrderId(), event.getReason());

      StockReleasedEvent releasedEvent =
          StockReleasedEvent.builder()
              .correlationId(event.getCorrelationId())
              .orderId(event.getOrderId())
              .orderCode(event.getOrderCode())
              .success(true)
              .message("Đã hoàn lại số lượng tồn kho giữ chỗ")
              .build();

      outboxService.saveEvent(
          "INVENTORY",
          event.getOrderCode(),
          "StockReleased",
          KafkaTopics.STOCK_RELEASED,
          releasedEvent);

      inboxService.markAsProcessed(
          event.getEventId(), consumerGroup, "ReleaseStock", event.getOrderCode());
      log.info("[InventorySaga] Stock successfully released for order #{}", event.getOrderCode());
  }
}
