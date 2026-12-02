package com.wedbackendservice.nextgen.module.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.event.saga.KafkaTopics;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.module.inventory.service.InventoryService;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.entity.OrderStatusHistory;
import com.wedbackendservice.nextgen.module.order.enums.OrderStatus;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderStatusHistoryRepository;
import com.wedbackendservice.nextgen.module.payment.entity.Payment;
import com.wedbackendservice.nextgen.module.payment.enums.PaymentStatus;
import com.wedbackendservice.nextgen.module.payment.repository.PaymentRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.voucher.entity.Voucher;
import com.wedbackendservice.nextgen.module.voucher.repository.VoucherRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderExpirationServiceTest {

  @Mock private OrderRepository orderRepository;
  @Mock private PaymentRepository paymentRepository;
  @Mock private VoucherRepository voucherRepository;
  @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;
  @Mock private InventoryService inventoryService;
  @Mock private OutboxService outboxService;

  private Clock fixedClock;
  private OrderExpirationService orderExpirationService;

  @BeforeEach
  void setUp() {
    fixedClock = Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC);
    orderExpirationService =
        new OrderExpirationService(
            orderRepository,
            paymentRepository,
            voucherRepository,
            orderStatusHistoryRepository,
            inventoryService,
            outboxService,
            fixedClock);
  }

  @Test
  @DisplayName("cancelSingleExpiredOrder sử dụng findByIdForUpdate và bỏ qua đơn đã thanh toán PAID")
  void cancelSingleExpiredOrder_PaidOrder_UsesLockAndSkips() {
    Order paidOrder =
        Order.builder()
            .orderId(101L)
            .orderCode("ORD-PAID-101")
            .status(OrderStatus.PENDING_PAYMENT.name())
            .paymentStatus("PAID")
            .build();
    when(orderRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(paidOrder));

    boolean cancelled = orderExpirationService.cancelSingleExpiredOrder(101L, 30);

    assertThat(cancelled).isFalse();
    verify(orderRepository).findByIdForUpdate(101L);
    verify(orderRepository, never()).findById(anyLong());
    verify(orderRepository, never()).save(any(Order.class));
    verifyNoInteractions(inventoryService, voucherRepository, paymentRepository, outboxService);
  }

  @Test
  @DisplayName(
      "cancelSingleExpiredOrder sử dụng findByIdForUpdate và bỏ qua đơn khách đã báo chuyển khoản CUSTOMER_NOTIFIED")
  void cancelSingleExpiredOrder_CustomerNotifiedOrder_UsesLockAndSkips() {
    Order notifiedOrder =
        Order.builder()
            .orderId(102L)
            .orderCode("ORD-NOTIFIED-102")
            .status(OrderStatus.PENDING_PAYMENT.name())
            .paymentStatus(PaymentStatus.CUSTOMER_NOTIFIED.name())
            .build();
    when(orderRepository.findByIdForUpdate(102L)).thenReturn(Optional.of(notifiedOrder));

    boolean cancelled = orderExpirationService.cancelSingleExpiredOrder(102L, 30);

    assertThat(cancelled).isFalse();
    verify(orderRepository).findByIdForUpdate(102L);
    verify(orderRepository, never()).findById(anyLong());
    verify(orderRepository, never()).save(any(Order.class));
    verifyNoInteractions(inventoryService, voucherRepository, paymentRepository, outboxService);
  }

  @Test
  @DisplayName(
      "cancelSingleExpiredOrder khóa đơn PENDING_PAYMENT quá hạn, giải phóng tồn kho, hoàn voucher và hủy đơn")
  void cancelSingleExpiredOrder_ExpiredPendingPayment_ReleasesStockAndDecrementsVoucher() {
    User customer = User.builder().userId(77L).fullName("Nguyễn Văn A").build();
    Voucher voucher = Voucher.builder().voucherId(88L).voucherCode("SAVE10").build();
    Order expiredOrder =
        Order.builder()
            .orderId(103L)
            .orderCode("ORD-EXP-103")
            .user(customer)
            .voucher(voucher)
            .status(OrderStatus.PENDING_PAYMENT.name())
            .paymentStatus(PaymentStatus.PENDING.name())
            .build();
    Payment payment =
        Payment.builder()
            .paymentId(55L)
            .order(expiredOrder)
            .status(PaymentStatus.PENDING.name())
            .build();

    when(orderRepository.findByIdForUpdate(103L)).thenReturn(Optional.of(expiredOrder));
    when(paymentRepository.findFirstByOrder_OrderIdOrderByCreatedAtDesc(103L))
        .thenReturn(Optional.of(payment));

    boolean cancelled = orderExpirationService.cancelSingleExpiredOrder(103L, 30);

    assertThat(cancelled).isTrue();
    assertThat(expiredOrder.getStatus()).isEqualTo(OrderStatus.CANCELLED.name());
    assertThat(expiredOrder.getPaymentStatus()).isEqualTo(PaymentStatus.EXPIRED.name());
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.EXPIRED.name());

    verify(orderRepository).findByIdForUpdate(103L);
    verify(orderRepository, never()).findById(anyLong());
    verify(inventoryService).releaseStockForOrder(eq(103L), anyString());
    verify(voucherRepository).decrementUsedCountAtomic(88L);
    verify(paymentRepository).save(payment);
    verify(orderRepository).save(expiredOrder);
    verify(orderStatusHistoryRepository).save(any(OrderStatusHistory.class));
    verify(outboxService)
        .saveEvent(
            eq("ORDER"),
            eq("ORD-EXP-103"),
            eq("OrderCancelled"),
            eq(KafkaTopics.ORDER_CANCELLED),
            anyMap());
  }
}
