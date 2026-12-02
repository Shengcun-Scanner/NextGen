package com.wedbackendservice.nextgen.core.listener.saga;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedbackendservice.nextgen.core.event.saga.KafkaTopics;
import com.wedbackendservice.nextgen.core.event.saga.OrderCreatedEvent;
import com.wedbackendservice.nextgen.core.event.saga.StockReservedEvent;
import com.wedbackendservice.nextgen.module.notification.service.InboxService;
import com.wedbackendservice.nextgen.module.order.port.out.cart.CartPort;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Event-driven consumer dọn giỏ hàng bất đồng bộ sau khi đơn hàng đã giữ kho thành công. */
@Slf4j
@Component
@RequiredArgsConstructor
public class CartEventListener {

  private static final String CONSUMER_GROUP = "nextgen-cart-cleanup";

  private final CartPort cartPort;
  private final InboxService inboxService;
  private final ObjectMapper objectMapper;

  @KafkaListener(topics = KafkaTopics.ORDER_CREATED, groupId = CONSUMER_GROUP)
  @Transactional
  public void handleOrderCreated(String payload) {
    OrderCreatedEvent event;
    try {
      event = objectMapper.readValue(payload, OrderCreatedEvent.class);
    } catch (JsonProcessingException e) {
      log.error("[CartEvent] Lỗi parse JSON OrderCreated: {}", e.getMessage(), e);
      return;
    }

    if (inboxService.isAlreadyProcessed(event.getEventId(), CONSUMER_GROUP)) {
      return;
    }

    if (event.isSyncCompleted() && !event.isBuyNow()) {
      clearCartItems(event.getUserId(), event.getItems());
    }

    inboxService.markAsProcessed(
        event.getEventId(), CONSUMER_GROUP, "OrderCreatedCartCleanup", event.getOrderCode());
  }

  @KafkaListener(topics = KafkaTopics.STOCK_RESERVED, groupId = CONSUMER_GROUP)
  @Transactional
  public void handleStockReserved(String payload) {
    StockReservedEvent event;
    try {
      event = objectMapper.readValue(payload, StockReservedEvent.class);
    } catch (JsonProcessingException e) {
      log.error("[CartEvent] Lỗi parse JSON StockReserved: {}", e.getMessage(), e);
      return;
    }

    if (inboxService.isAlreadyProcessed(event.getEventId(), CONSUMER_GROUP)) {
      return;
    }

    if (event.isSuccess() && !event.isBuyNow()) {
      clearCartItems(event.getUserId(), event.getItems());
    }

    inboxService.markAsProcessed(
        event.getEventId(), CONSUMER_GROUP, "StockReservedCartCleanup", event.getOrderCode());
  }

  private void clearCartItems(Long userId, List<OrderCreatedEvent.OrderItemDto> items) {
    if (userId != null && items != null && !items.isEmpty()) {
      Set<Long> variantIds =
          items.stream()
              .map(OrderCreatedEvent.OrderItemDto::getVariantId)
              .filter(Objects::nonNull)
              .collect(Collectors.toSet());
      if (!variantIds.isEmpty()) {
        cartPort.clearCartItems(userId, variantIds);
      }
    }
  }
}
