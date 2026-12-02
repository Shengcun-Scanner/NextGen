package com.wedbackendservice.nextgen.module.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.event.saga.PaymentResultEvent;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.module.cart.repository.CartItemRepository;
import com.wedbackendservice.nextgen.module.cart.repository.CartRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.inventory.service.InventoryService;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.repository.NotificationRepository;
import com.wedbackendservice.nextgen.module.order.adapter.out.persistence.InventoryPersistenceAdapter;
import com.wedbackendservice.nextgen.module.order.adapter.out.persistence.NotificationPersistenceAdapter;
import com.wedbackendservice.nextgen.module.order.adapter.out.persistence.PaymentPersistenceAdapter;
import com.wedbackendservice.nextgen.module.order.adapter.out.persistence.ShipmentPersistenceAdapter;
import com.wedbackendservice.nextgen.module.order.dto.client.request.OrderItemRequest;
import com.wedbackendservice.nextgen.module.order.dto.portal.request.PackExportOrderRequest;
import com.wedbackendservice.nextgen.module.order.port.out.product.ProductCatalogPort;
import com.wedbackendservice.nextgen.module.order.port.out.voucher.VoucherPort;
import com.wedbackendservice.nextgen.module.payment.dto.portal.response.PaymentLedgerSummaryResponse;
import com.wedbackendservice.nextgen.module.payment.enums.PaymentStatus;
import com.wedbackendservice.nextgen.module.payment.mapper.AdminPaymentMapper;
import com.wedbackendservice.nextgen.module.payment.service.portal.AdminPaymentsService;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.mapper.OrderMapper;
import com.wedbackendservice.nextgen.module.order.port.out.inventory.InventoryPort;
import com.wedbackendservice.nextgen.module.order.port.out.notification.NotificationPort;
import com.wedbackendservice.nextgen.module.order.port.out.payment.PaymentPort;
import com.wedbackendservice.nextgen.module.order.port.out.shipment.ShipmentPort;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderStatusHistoryRepository;
import com.wedbackendservice.nextgen.module.order.repository.ReturnRequestRepository;
import com.wedbackendservice.nextgen.module.payment.entity.Payment;
import com.wedbackendservice.nextgen.module.payment.repository.PaymentRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.shipment.repository.ShipmentRepository;
import com.wedbackendservice.nextgen.module.shipment.service.ShippingFeeCalculator;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.VoucherRepository;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrdersServiceTest {

  @Mock private SecurityHelper securityHelper;
  @Mock private OrderRepository orderRepository;
  @Mock private OrderItemRepository orderItemRepository;
  @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private InventoryTransactionRepository inventoryTransactionRepository;
  @Mock private ProductVariantRepository productVariantRepository;
  @Mock private VoucherRepository voucherRepository;
  @Mock private PromotionVariantRepository promotionVariantRepository;
  @Mock private ShipmentRepository shipmentRepository;
  @Mock private ReturnRequestRepository returnRequestRepository;
  @Mock private CartRepository cartRepository;
  @Mock private CartItemRepository cartItemRepository;
  @Mock private AuditLogRepository auditLogRepository;
  @Mock private TokenRedisService tokenRedisService;
  @Mock private PaymentRepository paymentRepository;
  @Mock private OutboxService outboxService;
  @Mock private InventoryService inventoryService;
  @Mock private ShippingFeeCalculator shippingFeeCalculator;
  @Mock private OrderExpirationService orderExpirationService;
  @Spy private java.time.Clock clock = java.time.Clock.systemDefaultZone();
  @Spy private OrderMapper orderMapper = Mappers.getMapper(OrderMapper.class);

  @Mock private NotificationRepository notificationRepository;
  @Mock private OrderStateService orderStateService;
  @Mock private OrdersQueryService ordersQueryService;

  private OrderFulfillmentService orderFulfillmentService;
  private OrdersService ordersService;

  @org.junit.jupiter.api.BeforeEach
  void setUp() {
    ShipmentPort shipmentPort = new ShipmentPersistenceAdapter(shipmentRepository);
    PaymentPort paymentPort = new PaymentPersistenceAdapter(paymentRepository);
    NotificationPort notificationPort = new NotificationPersistenceAdapter(notificationRepository);
    InventoryPort inventoryPort = new InventoryPersistenceAdapter(inventoryService);

    orderFulfillmentService =
        new OrderFulfillmentService(
            securityHelper,
            orderRepository,
            shipmentPort,
            paymentPort,
            notificationPort,
            auditLogRepository,
            orderStateService,
            inventoryPort,
            ordersQueryService,
            outboxService,
            clock);
    ordersService =
        new OrdersService(null, ordersQueryService, orderFulfillmentService, null, null);
  }

  @Test
  void packAndExportOrder_throwsWhenAtomicStockDeductionReturnsZero() {
    User staff = User.builder().userId(2L).fullName("Staff").role(Role.STAFF).build();
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(staff);

    Order order = Order.builder().orderId(10L).orderCode("DH10").status("CONFIRMED").build();
    when(orderRepository.findById(10L)).thenReturn(Optional.of(order));

    when(inventoryService.exportStockForOrderWithDetails(eq(10L), eq(staff), any()))
        .thenReturn(java.util.List.of());

    assertThatThrownBy(() -> ordersService.packAndExportOrder(10L, new PackExportOrderRequest()))
        .isInstanceOf(AppException.class)
        .extracting(ex -> ((AppException) ex).getErrorCode())
        .isEqualTo(ErrorCode.ERR_STOCK_INSUFFICIENT);
  }

  @Test
  void customerNotifyPayment_rejectsNonOwnerCustomer() {
    User attacker = User.builder().userId(99L).fullName("Other").role(Role.CUSTOMER).build();
    User owner = User.builder().userId(10L).fullName("Owner").role(Role.CUSTOMER).build();
    Order order =
        Order.builder()
            .orderId(500L)
            .orderCode("DH500")
            .user(owner)
            .paymentStatus("UNPAID")
            .build();

    when(securityHelper.getCurrentUser()).thenReturn(attacker);
    when(orderRepository.findById(500L)).thenReturn(Optional.of(order));

    assertThatThrownBy(() -> ordersService.customerNotifyPayment(500L, "Đã chuyển khoản"))
        .isInstanceOf(AppException.class)
        .extracting(ex -> ((AppException) ex).getErrorCode())
        .isEqualTo(ErrorCode.FORBIDDEN);
  }

  @Test
  void confirmOrderPayment_preservesExistingQrTransactionRefAndGeneratesWhenBlank() {
    User staff = User.builder().userId(2L).fullName("Staff").role(Role.STAFF).build();
    when(securityHelper.getCurrentUser()).thenReturn(staff);
    when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
    when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

    // Case 1: Existing QR payment already has PAY... transactionRef -> must be preserved
    Order orderWithQrRef =
        Order.builder()
            .orderId(601L)
            .orderCode("DH601")
            .status("PENDING_PAYMENT")
            .paymentStatus("CUSTOMER_NOTIFIED")
            .paymentMethod("BANK_TRANSFER")
            .finalAmount(BigDecimal.valueOf(2_500_000))
            .build();
    Payment qrPayment =
        Payment.builder()
            .paymentId(801L)
            .order(orderWithQrRef)
            .paymentMethod("BANK_TRANSFER")
            .paymentProvider("SIMULATED_QR")
            .transactionRef("PAY202612020001")
            .status("CUSTOMER_NOTIFIED")
            .amount(BigDecimal.valueOf(2_500_000))
            .build();
    when(orderRepository.findByIdForUpdate(601L)).thenReturn(Optional.of(orderWithQrRef));
    when(paymentRepository.findFirstByOrder_OrderIdOrderByCreatedAtDesc(601L))
        .thenReturn(Optional.of(qrPayment));

    ordersService.confirmOrderPayment(601L, "Đã nhận QR");

    assertThat(qrPayment.getTransactionRef()).isEqualTo("PAY202612020001");
    assertThat(qrPayment.getStatus()).isEqualTo("SUCCESS");

    ArgumentCaptor<PaymentResultEvent> eventCaptor =
        ArgumentCaptor.forClass(PaymentResultEvent.class);
    verify(outboxService)
        .saveEvent(eq("PAYMENT"), eq("DH601"), eq("PaymentSucceeded"), any(), eventCaptor.capture());
    assertThat(eventCaptor.getValue().getTransactionRef()).isEqualTo("PAY202612020001");

    // Case 2: Existing payment without transactionRef -> generates TXN-...
    Order orderWithoutRef =
        Order.builder()
            .orderId(602L)
            .orderCode("DH602")
            .status("PENDING_PAYMENT")
            .paymentStatus("PENDING")
            .paymentMethod("BANK_TRANSFER")
            .finalAmount(BigDecimal.valueOf(1_200_000))
            .build();
    Payment blankRefPayment =
        Payment.builder()
            .paymentId(802L)
            .order(orderWithoutRef)
            .paymentMethod("BANK_TRANSFER")
            .status("PENDING")
            .transactionRef("   ")
            .amount(BigDecimal.valueOf(1_200_000))
            .build();
    when(orderRepository.findByIdForUpdate(602L)).thenReturn(Optional.of(orderWithoutRef));
    when(paymentRepository.findFirstByOrder_OrderIdOrderByCreatedAtDesc(602L))
        .thenReturn(Optional.of(blankRefPayment));

    ordersService.confirmOrderPayment(602L, "Xác nhận tay");

    assertThat(blankRefPayment.getTransactionRef()).startsWith("TXN-");
    assertThat(blankRefPayment.getStatus()).isEqualTo("SUCCESS");
  }

  @Test
  void orderPricingService_validateAndConsolidateItems_blocksOverflowAndExcessiveQuantity() {
    OrderPricingService pricingService =
        new OrderPricingService(
            org.mockito.Mockito.mock(ProductCatalogPort.class),
            org.mockito.Mockito.mock(VoucherPort.class),
            shippingFeeCalculator);

    java.util.List<OrderItemRequest> overflowItems =
        java.util.List.of(
            OrderItemRequest.builder().variantId(1L).quantity(Integer.MAX_VALUE).build(),
            OrderItemRequest.builder().variantId(1L).quantity(1).build());

    assertThatThrownBy(() -> pricingService.validateAndConsolidateItems(overflowItems))
        .isInstanceOf(AppException.class)
        .extracting(ex -> ((AppException) ex).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);

    java.util.List<OrderItemRequest> overLimitItems =
        java.util.List.of(
            OrderItemRequest.builder().variantId(1L).quantity(500).build(),
            OrderItemRequest.builder().variantId(1L).quantity(500).build());

    assertThatThrownBy(() -> pricingService.validateAndConsolidateItems(overLimitItems))
        .isInstanceOf(AppException.class)
        .extracting(ex -> ((AppException) ex).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }

  @Test
  void adminPaymentsService_getLedgerSummary_separatesRefundPendingFromTotalPending() {
    AdminPaymentsService adminPaymentsService =
        new AdminPaymentsService(
            paymentRepository,
            securityHelper,
            org.mockito.Mockito.mock(AdminPaymentMapper.class));

    when(paymentRepository.summarizePayments(any(), any()))
        .thenReturn(
            java.util.List.of(
                new Object[] {
                  PaymentStatus.PENDING.name(), "BANK_TRANSFER", 2L, BigDecimal.valueOf(200000)
                },
                new Object[] {
                  PaymentStatus.REFUND_PENDING.name(),
                  "BANK_TRANSFER",
                  1L,
                  BigDecimal.valueOf(150000)
                }));

    PaymentLedgerSummaryResponse summary = adminPaymentsService.getLedgerSummary(null, null);

    assertThat(summary.getTotalPending()).isEqualByComparingTo("200000");
    assertThat(summary.getTotalRefundPending()).isEqualByComparingTo("150000");
    assertThat(summary.getPendingTransactions()).isEqualTo(2L);
  }

  @Test
  void ordersService_getAdminOrders_forwardsSearchAndDateFilters() {
    java.time.LocalDate from = java.time.LocalDate.of(2026, 12, 1);
    java.time.LocalDate to = java.time.LocalDate.of(2026, 12, 2);

    ordersService.getAdminOrders(1, 10, "ALL", "ALL", "DH-123", from, to);

    verify(ordersQueryService).getAdminOrders(1, 10, "ALL", "ALL", "DH-123", from, to);
  }
}
