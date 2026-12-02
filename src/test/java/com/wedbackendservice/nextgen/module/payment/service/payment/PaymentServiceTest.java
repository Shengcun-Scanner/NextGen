package com.wedbackendservice.nextgen.module.payment.service.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.config.BankTransferConfig;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.inventory.service.InventoryService;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.enums.OrderStatus;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderStatusHistoryRepository;
import com.wedbackendservice.nextgen.module.order.service.OrderStateService;
import com.wedbackendservice.nextgen.module.payment.dto.client.request.CreatePaymentIntentRequest;
import com.wedbackendservice.nextgen.module.payment.dto.client.request.SimulateCallbackRequest;
import com.wedbackendservice.nextgen.module.payment.dto.client.response.PaymentIntentResponse;
import com.wedbackendservice.nextgen.module.payment.dto.client.response.SimulateCallbackResponse;
import com.wedbackendservice.nextgen.module.payment.entity.Payment;
import com.wedbackendservice.nextgen.module.payment.enums.PaymentMethod;
import com.wedbackendservice.nextgen.module.payment.enums.PaymentStatus;
import com.wedbackendservice.nextgen.module.payment.repository.PaymentRepository;
import com.wedbackendservice.nextgen.module.payment.service.client.PaymentService;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import com.wedbackendservice.nextgen.module.voucher.entity.Voucher;
import com.wedbackendservice.nextgen.module.voucher.repository.VoucherRepository;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

  @Mock private PaymentRepository paymentRepository;

  @Mock private OrderRepository orderRepository;

  @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;

  @Mock private SecurityHelper securityHelper;

  @Mock private BankTransferConfig bankTransferConfig;

  @Mock private InventoryService inventoryService;

  @Mock private OutboxService outboxService;

  @Mock private OrderStateService orderStateService;

  @Mock private VoucherRepository voucherRepository;

  @InjectMocks private PaymentService paymentService;

  private User adminUser;
  private User customerUser;
  private Order sampleOrder;
  private Payment samplePayment;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(paymentService, "voucherRepository", voucherRepository);
    adminUser = User.builder().userId(1L).role(Role.ADMIN).build();
    customerUser = User.builder().userId(2L).role(Role.CUSTOMER).build();
    sampleOrder =
        Order.builder()
            .orderId(10L)
            .orderCode("ORD100")
            .user(customerUser)
            .totalAmount(BigDecimal.valueOf(250000))
            .finalAmount(BigDecimal.valueOf(250000))
            .status("PENDING")
            .paymentStatus("PENDING")
            .build();
    samplePayment =
        Payment.builder()
            .paymentId(100L)
            .order(sampleOrder)
            .paymentMethod("COD")
            .amount(BigDecimal.valueOf(250000))
            .transactionRef("PAY-TEST-001")
            .status(PaymentStatus.PENDING.name())
            .build();
  }

  @Test
  void simulateCallback_asAdmin_updatesPaymentAndOrderStatusToSuccess() {
    when(securityHelper.authenticateAdmin()).thenReturn(adminUser);
    when(paymentRepository.findByTransactionRef("PAY-TEST-001"))
        .thenReturn(Optional.of(samplePayment));
    when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(sampleOrder));
    when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
    when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

    SimulateCallbackRequest request =
        SimulateCallbackRequest.builder()
            .transactionRef("PAY-TEST-001")
            .amount(BigDecimal.valueOf(250000))
            .success(true)
            .build();

    SimulateCallbackResponse response = paymentService.simulateCallback(request);

    assertThat(response.getStatus()).isEqualTo(PaymentStatus.SUCCESS.name());
    assertThat(response.getOrderPaymentStatus()).isEqualTo("PAID");
    verify(securityHelper).authenticateAdmin();
    verify(paymentRepository).save(samplePayment);
    verify(orderRepository).save(sampleOrder);
  }

  @Test
  void simulateCallback_notAdmin_throwsForbidden() {
    when(securityHelper.authenticateAdmin()).thenThrow(new AppException(ErrorCode.FORBIDDEN));

    SimulateCallbackRequest request =
        SimulateCallbackRequest.builder().transactionRef("PAY-TEST-001").success(true).build();

    assertThatThrownBy(() -> paymentService.simulateCallback(request))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.FORBIDDEN);

    verify(paymentRepository, never()).findByTransactionRef(any());
  }

  @Test
  void createPaymentIntent_cod_rejected() {
    when(securityHelper.getCurrentUser()).thenReturn(customerUser);
    when(orderRepository.findById(10L)).thenReturn(Optional.of(sampleOrder));

    CreatePaymentIntentRequest request =
        CreatePaymentIntentRequest.builder().orderId(10L).paymentMethod(PaymentMethod.COD).build();

    assertThatThrownBy(() -> paymentService.createPaymentIntent(request))
        .isInstanceOf(AppException.class)
        .hasMessageContaining("COD");
  }

  @Test
  void createPaymentIntent_expiredOrder_rejected() {
    when(securityHelper.getCurrentUser()).thenReturn(customerUser);
    when(bankTransferConfig.getExpireMinutes()).thenReturn(30);

    Order expiredOrder =
        Order.builder()
            .orderId(11L)
            .orderCode("ORD101")
            .user(customerUser)
            .status("PENDING_PAYMENT")
            .paymentMethod("BANK_TRANSFER")
            .paymentStatus("UNPAID")
            .totalAmount(BigDecimal.valueOf(500000))
            .finalAmount(BigDecimal.valueOf(500000))
            .createdAt(java.time.LocalDateTime.now().minusMinutes(31))
            .build();
    when(orderRepository.findById(11L)).thenReturn(Optional.of(expiredOrder));

    CreatePaymentIntentRequest request =
        CreatePaymentIntentRequest.builder()
            .orderId(11L)
            .paymentMethod(PaymentMethod.BANK_TRANSFER)
            .build();

    assertThatThrownBy(() -> paymentService.createPaymentIntent(request))
        .isInstanceOf(AppException.class)
        .hasMessageContaining("hết thời hạn");
  }

  @Test
  void simulateSuccess_whenDemoDisabled_throwsForbidden() {
    assertThatThrownBy(() -> paymentService.simulateSuccess(100L))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.FORBIDDEN);
  }

  @Test
  void createPaymentIntent_includesDemoEnabledFlag() {
    paymentService.setPaymentDemoEnabled(true);
    when(securityHelper.getCurrentUser()).thenReturn(customerUser);
    Order btOrder =
        Order.builder()
            .orderId(12L)
            .orderCode("ORD102")
            .user(customerUser)
            .status("PENDING_PAYMENT")
            .paymentMethod("BANK_TRANSFER")
            .paymentStatus("UNPAID")
            .totalAmount(BigDecimal.valueOf(500000))
            .finalAmount(BigDecimal.valueOf(500000))
            .createdAt(java.time.LocalDateTime.now())
            .build();
    when(orderRepository.findById(12L)).thenReturn(Optional.of(btOrder));
    when(paymentRepository.findFirstByOrder_OrderIdOrderByCreatedAtDesc(12L))
        .thenReturn(Optional.empty());
    when(paymentRepository.save(any(Payment.class)))
        .thenAnswer(
            inv -> {
              Payment p = inv.getArgument(0);
              p.setPaymentId(201L);
              return p;
            });
    when(bankTransferConfig.getExpireMinutes()).thenReturn(15);
    when(bankTransferConfig.isConfigured()).thenReturn(true);
    when(bankTransferConfig.getBankName()).thenReturn("MBBank");
    when(bankTransferConfig.getAccountNumber()).thenReturn("123456");
    when(bankTransferConfig.getAccountName()).thenReturn("NEXTGEN");

    PaymentIntentResponse response =
        paymentService.createPaymentIntent(
            CreatePaymentIntentRequest.builder()
                .orderId(12L)
                .paymentMethod(PaymentMethod.BANK_TRANSFER)
                .build());

    assertThat(response.getDemoEnabled()).isTrue();
  }

  @Test
  void simulateFailure_releasesStockAndDecrementsVoucherUsedCount() {
    paymentService.setPaymentDemoEnabled(true);
    Voucher voucher = Voucher.builder().voucherId(77L).voucherCode("SALE10").build();
    Order btOrder =
        Order.builder()
            .orderId(13L)
            .orderCode("ORD103")
            .user(customerUser)
            .voucher(voucher)
            .status("PENDING_PAYMENT")
            .paymentMethod("BANK_TRANSFER")
            .paymentStatus("UNPAID")
            .build();
    Payment payment =
        Payment.builder()
            .paymentId(202L)
            .order(btOrder)
            .paymentMethod("BANK_TRANSFER")
            .transactionRef("PAY-FAIL-01")
            .status(PaymentStatus.PENDING.name())
            .build();

    when(securityHelper.getCurrentUser()).thenReturn(customerUser);
    when(paymentRepository.findById(202L)).thenReturn(Optional.of(payment));

    SimulateCallbackResponse response = paymentService.simulateFailure(202L, "Khách hủy");

    assertThat(response.getStatus()).isEqualTo(PaymentStatus.FAILED.name());
    assertThat(btOrder.getStatus()).isEqualTo(OrderStatus.CANCELLED.name());
    verify(inventoryService).releaseStockForOrder(13L, "Khách hủy");
    verify(voucherRepository).decrementUsedCountAtomic(77L);
    verify(orderStateService)
        .transition(eq(btOrder), eq(OrderStatus.CANCELLED), eq(customerUser), anyString());
    verify(orderRepository).save(btOrder);
  }

  @Test
  void simulateCallback_failure_releasesStockDecrementsVoucherAndCancelsOrder() {
    Voucher voucher = Voucher.builder().voucherId(88L).voucherCode("VOUCHER88").build();
    Order pendingPaymentOrder =
        Order.builder()
            .orderId(14L)
            .orderCode("ORD104")
            .user(customerUser)
            .voucher(voucher)
            .status(OrderStatus.PENDING_PAYMENT.name())
            .paymentStatus("UNPAID")
            .build();
    Payment payment =
        Payment.builder()
            .paymentId(203L)
            .order(pendingPaymentOrder)
            .paymentMethod("BANK_TRANSFER")
            .amount(BigDecimal.valueOf(250000))
            .transactionRef("PAY-CB-FAIL")
            .status(PaymentStatus.PENDING.name())
            .build();

    when(securityHelper.authenticateAdmin()).thenReturn(adminUser);
    when(paymentRepository.findByTransactionRef("PAY-CB-FAIL")).thenReturn(Optional.of(payment));
    when(orderRepository.findByIdForUpdate(14L)).thenReturn(Optional.of(pendingPaymentOrder));
    when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
    when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

    SimulateCallbackRequest request =
        SimulateCallbackRequest.builder()
            .transactionRef("PAY-CB-FAIL")
            .amount(BigDecimal.valueOf(250000))
            .success(false)
            .build();

    SimulateCallbackResponse response = paymentService.simulateCallback(request);

    assertThat(response.getStatus()).isEqualTo(PaymentStatus.FAILED.name());
    assertThat(pendingPaymentOrder.getStatus()).isEqualTo(OrderStatus.CANCELLED.name());
    assertThat(pendingPaymentOrder.getCancelReason()).isNotBlank();
    verify(inventoryService).releaseStockForOrder(eq(14L), anyString());
    verify(voucherRepository).decrementUsedCountAtomic(88L);
    verify(orderStateService)
        .transition(eq(pendingPaymentOrder), eq(OrderStatus.CANCELLED), isNull(), anyString());
    verify(orderRepository).save(pendingPaymentOrder);

    // Second callback on already CANCELLED order must be rejected and not decrement voucher again
    assertThatThrownBy(() -> paymentService.simulateCallback(request))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_REQUEST);
    verify(voucherRepository, times(1)).decrementUsedCountAtomic(88L);
  }

  @Test
  void simulateFailure_rejectsAlreadyPaidOrNonPendingOrder() {
    paymentService.setPaymentDemoEnabled(true);
    Order paidOrder =
        Order.builder()
            .orderId(15L)
            .orderCode("ORD105")
            .user(customerUser)
            .status(OrderStatus.WAITING_CONFIRMATION.name())
            .paymentStatus("PAID")
            .build();
    Payment payment =
        Payment.builder()
            .paymentId(204L)
            .order(paidOrder)
            .paymentMethod("BANK_TRANSFER")
            .status(PaymentStatus.PENDING.name())
            .build();

    when(securityHelper.getCurrentUser()).thenReturn(customerUser);
    when(paymentRepository.findById(204L)).thenReturn(Optional.of(payment));

    assertThatThrownBy(() -> paymentService.simulateFailure(204L, "Hủy"))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_REQUEST);
    verify(inventoryService, never()).releaseStockForOrder(any(), any());
  }

  @Test
  void createPaymentIntent_cancelsExpiredPendingPaymentAndCreatesNew() {
    when(securityHelper.getCurrentUser()).thenReturn(customerUser);
    Order btOrder =
        Order.builder()
            .orderId(16L)
            .orderCode("ORD106")
            .user(customerUser)
            .status(OrderStatus.PENDING_PAYMENT.name())
            .paymentMethod("BANK_TRANSFER")
            .paymentStatus("UNPAID")
            .finalAmount(BigDecimal.valueOf(300000))
            .createdAt(java.time.LocalDateTime.now().minusMinutes(10))
            .build();
    Payment oldPending =
        Payment.builder()
            .paymentId(205L)
            .order(btOrder)
            .paymentMethod("BANK_TRANSFER")
            .status(PaymentStatus.PENDING.name())
            .createdAt(java.time.LocalDateTime.now().minusMinutes(25))
            .build();

    when(orderRepository.findById(16L)).thenReturn(Optional.of(btOrder));
    when(bankTransferConfig.getExpireMinutes()).thenReturn(20);
    when(bankTransferConfig.isConfigured()).thenReturn(true);
    when(bankTransferConfig.getBankName()).thenReturn("MBBank");
    when(bankTransferConfig.getAccountNumber()).thenReturn("123456");
    when(bankTransferConfig.getAccountName()).thenReturn("NEXTGEN");
    when(paymentRepository.findFirstByOrder_OrderIdOrderByCreatedAtDesc(16L))
        .thenReturn(Optional.of(oldPending));
    when(paymentRepository.findByOrder_OrderId(16L)).thenReturn(java.util.List.of(oldPending));
    when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

    paymentService.createPaymentIntent(
        CreatePaymentIntentRequest.builder()
            .orderId(16L)
            .paymentMethod(PaymentMethod.BANK_TRANSFER)
            .build());

    assertThat(oldPending.getStatus()).isEqualTo(PaymentStatus.CANCELLED.name());
  }

  @Test
  void simulateCallback_rejectsExpiredPayment() {
    Order order =
        Order.builder()
            .orderId(17L)
            .orderCode("ORD107")
            .status(OrderStatus.PENDING_PAYMENT.name())
            .paymentStatus("UNPAID")
            .build();
    Payment expiredPayment =
        Payment.builder()
            .paymentId(206L)
            .order(order)
            .transactionRef("PAY-EXP-01")
            .amount(BigDecimal.valueOf(100000))
            .status(PaymentStatus.EXPIRED.name())
            .build();

    when(securityHelper.authenticateAdmin()).thenReturn(adminUser);
    when(paymentRepository.findByTransactionRef("PAY-EXP-01"))
        .thenReturn(Optional.of(expiredPayment));
    when(orderRepository.findByIdForUpdate(17L)).thenReturn(Optional.of(order));

    SimulateCallbackRequest request =
        SimulateCallbackRequest.builder()
            .transactionRef("PAY-EXP-01")
            .amount(BigDecimal.valueOf(100000))
            .success(true)
            .build();

    assertThatThrownBy(() -> paymentService.simulateCallback(request))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_REQUEST);
  }
}
