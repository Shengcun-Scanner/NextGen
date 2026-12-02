package com.wedbackendservice.nextgen.module.payment.service.client;

import com.wedbackendservice.nextgen.core.config.BankTransferConfig;
import com.wedbackendservice.nextgen.core.event.saga.KafkaTopics;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.core.realtime.PortalEventPublisher;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.util.DateTimeUtil;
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
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import com.wedbackendservice.nextgen.module.voucher.repository.VoucherRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

  private static final DateTimeFormatter REF_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
  private static final String ORDER_PAID = "PAID";

  private final PaymentRepository paymentRepository;
  private final OrderRepository orderRepository;
  private final OrderStatusHistoryRepository orderStatusHistoryRepository;
  private final SecurityHelper securityHelper;
  private final BankTransferConfig bankTransferConfig;
  private final InventoryService inventoryService;
  private final OutboxService outboxService;
  private final OrderStateService orderStateService;

  @Autowired(required = false)
  private Clock clock;

  @Autowired(required = false)
  private PortalEventPublisher portalEventPublisher;

  @Autowired(required = false)
  private VoucherRepository voucherRepository;

  @Value("${app.payment.demo-enabled:false}")
  private boolean paymentDemoEnabled = false;

  public void setPaymentDemoEnabled(boolean paymentDemoEnabled) {
    this.paymentDemoEnabled = paymentDemoEnabled;
  }

  /**
   * API 10.1: tạo thanh toán QR mô phỏng (chỉ dành cho BANK_TRANSFER). COD tuyệt đối không hiển thị
   * QR và không yêu cầu thanh toán trước.
   */
  @Transactional
  public PaymentIntentResponse createPaymentIntent(CreatePaymentIntentRequest request) {
    User user = securityHelper.getCurrentUser();
    Order order =
        orderRepository
            .findById(request.getOrderId())
            .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));

    boolean owner = order.getUser() != null && user.getUserId().equals(order.getUser().getUserId());
    if (!owner && user.getRole() != Role.ADMIN) {
      throw new AppException(ErrorCode.FORBIDDEN);
    }
    if (ORDER_PAID.equalsIgnoreCase(order.getPaymentStatus())) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Đơn hàng đã được thanh toán.");
    }
    if ("CANCELLED".equalsIgnoreCase(order.getStatus())
        || "REFUNDED".equalsIgnoreCase(order.getStatus())) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Đơn hàng đã huỷ, không thể thanh toán.");
    }

    PaymentMethod method = request.getPaymentMethod();
    if (method == PaymentMethod.COD) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Phương thức COD thanh toán khi nhận hàng, không hỗ trợ tạo mã QR hoặc thanh toán trước.");
    }
    if (OrderStatus.PENDING.name().equalsIgnoreCase(order.getStatus())) {
      throw new AppException(
          ErrorCode.ERR_ORDER_PROCESSING,
          "Đơn hàng đang được kiểm tra tồn kho, vui lòng thử lại sau giây lát.");
    }

    int expireMins = Math.max(bankTransferConfig.getExpireMinutes(), 1);
    LocalDateTime now = LocalDateTime.now(clock != null ? clock : Clock.systemDefaultZone());
    LocalDateTime deadline =
        order.getCreatedAt() != null
            ? order.getCreatedAt().plusMinutes(expireMins)
            : now.plusMinutes(expireMins);
    if (order.getCreatedAt() != null
        && OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(order.getStatus())
        && !PaymentStatus.CUSTOMER_NOTIFIED.name().equalsIgnoreCase(order.getPaymentStatus())
        && !now.isBefore(deadline)) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Mã QR đã hết thời hạn thanh toán. Vui lòng đặt đơn mới.");
    }

    BigDecimal amount =
        order.getFinalAmount() != null ? order.getFinalAmount() : order.getTotalAmount();
    if (amount == null || amount.signum() <= 0) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Số tiền thanh toán không hợp lệ.");
    }

    Payment payment = findReusablePending(order, method, expireMins, now);
    if (payment == null) {
      cancelPendingPayments(order.getOrderId(), null);
      payment =
          Payment.builder()
              .order(order)
              .paymentMethod(method.name())
              .paymentProvider("SIMULATED_QR")
              .amount(amount)
              .transactionRef(generateTransactionRef())
              .status(PaymentStatus.PENDING.name())
              .build();
      payment = paymentRepository.save(payment);
    } else if (payment.getTransactionRef() == null || payment.getTransactionRef().isBlank()) {
      payment.setTransactionRef(generateTransactionRef());
      payment = paymentRepository.save(payment);
    }

    PaymentIntentResponse.PaymentIntentResponseBuilder builder =
        PaymentIntentResponse.builder()
            .paymentId(payment.getPaymentId())
            .orderId(order.getOrderId())
            .orderCode(order.getOrderCode())
            .paymentMethod(payment.getPaymentMethod())
            .amount(payment.getAmount())
            .status(payment.getStatus())
            .transactionRef(payment.getTransactionRef())
            .createdAt(payment.getCreatedAt());

    if (!bankTransferConfig.isConfigured()) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Chưa cấu hình tài khoản nhận chuyển khoản (payment.bank-transfer).");
    }
    long remainingSeconds = Math.max(0L, ChronoUnit.SECONDS.between(now, deadline));
    builder
        .bankName(bankTransferConfig.getBankName())
        .bankAccountNumber(bankTransferConfig.getAccountNumber())
        .bankAccountName(bankTransferConfig.getAccountName())
        .bankBranch(bankTransferConfig.getBranch())
        .transferContent(bankTransferConfig.buildTransferContent(payment.getTransactionRef()))
        .qrContent(bankTransferConfig.buildQrContent(payment.getTransactionRef()))
        .expiresAt(deadline)
        .paymentDeadline(DateTimeUtil.formatIsoInstant(deadline))
        .remainingSeconds(remainingSeconds)
        .serverTime(DateTimeUtil.formatIsoInstant(now))
        .demoEnabled(paymentDemoEnabled)
        .message("Quét mã QR hoặc chuyển khoản đúng nội dung để thanh toán.");

    return builder.build();
  }

  /**
   * API Giả lập thanh toán thành công (Simulate Success) POST
   * /api/v1/payments/{paymentId}/simulate-success
   */
  @Transactional
  public SimulateCallbackResponse simulateSuccess(Long paymentId) {
    if (!paymentDemoEnabled) {
      throw new AppException(
          ErrorCode.FORBIDDEN,
          "Chức năng giả lập thanh toán đã bị tắt trên môi trường này.");
    }
    User user = securityHelper.getCurrentUser();
    Payment payment =
        paymentRepository
            .findById(paymentId)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.INVALID_REQUEST,
                        "Không tìm thấy giao dịch thanh toán ID " + paymentId));

    Order order = payment.getOrder();
    if (order == null) {
      throw new AppException(ErrorCode.ORDER_NOT_FOUND);
    }

    boolean isOwner =
        order.getUser() != null && user.getUserId().equals(order.getUser().getUserId());
    boolean isStaffOrAdmin = user.getRole() == Role.ADMIN || user.getRole() == Role.STAFF;
    if (!isOwner && !isStaffOrAdmin) {
      throw new AppException(ErrorCode.FORBIDDEN);
    }

    if ("COD".equalsIgnoreCase(payment.getPaymentMethod())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Đơn hàng COD thanh toán khi nhận hàng, không giả lập thanh toán QR.");
    }

    if (PaymentStatus.SUCCESS.name().equalsIgnoreCase(payment.getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Giao dịch đã được thanh toán thành công trước đó.");
    }

    if (PaymentStatus.CANCELLED.name().equalsIgnoreCase(payment.getStatus())
        || PaymentStatus.EXPIRED.name().equalsIgnoreCase(payment.getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Giao dịch đã bị hủy hoặc hết hạn, không thể thanh toán.");
    }

    validateOrderCanSimulate(order);

    LocalDateTime now = LocalDateTime.now(clock != null ? clock : Clock.systemDefaultZone());
    int expireMins = Math.max(bankTransferConfig.getExpireMinutes(), 1);
    if (order.getCreatedAt() != null
        && OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(order.getStatus())
        && !PaymentStatus.CUSTOMER_NOTIFIED.name().equalsIgnoreCase(order.getPaymentStatus())
        && !now.isBefore(order.getCreatedAt().plusMinutes(expireMins))) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Mã QR đã hết thời hạn thanh toán, không thể xác nhận giao dịch.");
    }

    payment.setStatus(PaymentStatus.SUCCESS.name());
    payment.setPaidAt(now);
    paymentRepository.save(payment);
    cancelPendingPayments(order.getOrderId(), payment.getPaymentId());

    order.setPaymentStatus("PAID");
    orderStateService.transition(
        order,
        OrderStatus.WAITING_CONFIRMATION,
        user,
        "Thanh toán QR Demo thành công (Giao dịch: "
            + payment.getTransactionRef()
            + "). Đơn hàng chuyển sang Chờ xác nhận.");
    order.setStatus(OrderStatus.WAITING_CONFIRMATION.name());
    order.setUpdatedAt(now);
    orderRepository.save(order);

    Map<String, Object> payload = new java.util.HashMap<>();
    payload.put("paymentId", payment.getPaymentId());
    payload.put("orderId", order.getOrderId());
    payload.put("orderCode", order.getOrderCode() != null ? order.getOrderCode() : "");
    payload.put(
        "transactionRef", payment.getTransactionRef() != null ? payment.getTransactionRef() : "");
    payload.put("amount", payment.getAmount() != null ? payment.getAmount() : BigDecimal.ZERO);
    payload.put("status", "SUCCESS");
    payload.put("paidAt", now.toString());

    outboxService.saveProcessedEvent(
        "PAYMENT",
        order.getOrderCode() != null ? order.getOrderCode() : String.valueOf(order.getOrderId()),
        "PaymentSucceeded",
        KafkaTopics.PAYMENT_EVENTS,
        payload);

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "PAYMENT_SUCCEEDED",
          order.getOrderCode(),
          "Đơn #" + order.getOrderCode() + " đã thanh toán QR thành công");
    }

    return SimulateCallbackResponse.builder()
        .paymentId(payment.getPaymentId())
        .transactionRef(payment.getTransactionRef())
        .status(PaymentStatus.SUCCESS.name())
        .orderId(order.getOrderId())
        .orderCode(order.getOrderCode())
        .orderPaymentStatus("PAID")
        .paidAt(now)
        .message("Thanh toán QR Demo thành công! Đơn hàng đã chuyển sang trạng thái Chờ xác nhận.")
        .build();
  }

  /**
   * API Giả lập thanh toán thất bại (Simulate Failure) POST
   * /api/v1/payments/{paymentId}/simulate-failure
   */
  @Transactional
  public SimulateCallbackResponse simulateFailure(Long paymentId, String reason) {
    if (!paymentDemoEnabled) {
      throw new AppException(
          ErrorCode.FORBIDDEN,
          "Chức năng giả lập thanh toán đã bị tắt trên môi trường này.");
    }
    User user = securityHelper.getCurrentUser();
    Payment payment =
        paymentRepository
            .findById(paymentId)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.INVALID_REQUEST,
                        "Không tìm thấy giao dịch thanh toán ID " + paymentId));

    Order order = payment.getOrder();
    if (order == null) {
      throw new AppException(ErrorCode.ORDER_NOT_FOUND);
    }

    boolean isOwner =
        order.getUser() != null && user.getUserId().equals(order.getUser().getUserId());
    boolean isStaffOrAdmin = user.getRole() == Role.ADMIN || user.getRole() == Role.STAFF;
    if (!isOwner && !isStaffOrAdmin) {
      throw new AppException(ErrorCode.FORBIDDEN);
    }

    if (PaymentStatus.SUCCESS.name().equalsIgnoreCase(payment.getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Giao dịch đã thanh toán thành công, không thể giả lập thất bại.");
    }
    if (PaymentStatus.CANCELLED.name().equalsIgnoreCase(payment.getStatus())
        || PaymentStatus.EXPIRED.name().equalsIgnoreCase(payment.getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Giao dịch đã bị hủy hoặc hết hạn, không thể giả lập.");
    }
    validateOrderCanSimulate(order);

    LocalDateTime now = LocalDateTime.now();
    payment.setStatus(PaymentStatus.FAILED.name());
    paymentRepository.save(payment);
    cancelPendingPayments(order.getOrderId(), payment.getPaymentId());

    String failReason =
        reason != null && !reason.isBlank()
            ? reason.trim()
            : "Khách hàng hủy hoặc thanh toán không thành công";

    // Giải phóng tồn kho đúng 1 lần
    if (inventoryService != null) {
      inventoryService.releaseStockForOrder(order.getOrderId(), failReason);
    }
    releaseOrderVoucherIfPresent(order);

    order.setPaymentStatus(PaymentStatus.FAILED.name());
    order.setCancelReason("Thanh toán thất bại: " + failReason);
    orderStateService.transition(
        order,
        OrderStatus.CANCELLED,
        user,
        "Thanh toán QR Demo thất bại. Hệ thống đã tự động hủy đơn và giải phóng tồn kho.");
    order.setStatus(OrderStatus.CANCELLED.name());
    order.setUpdatedAt(now);
    orderRepository.save(order);

    Map<String, Object> failPayload = new java.util.HashMap<>();
    failPayload.put("paymentId", payment.getPaymentId());
    failPayload.put("orderId", order.getOrderId());
    failPayload.put("orderCode", order.getOrderCode() != null ? order.getOrderCode() : "");
    failPayload.put(
        "transactionRef", payment.getTransactionRef() != null ? payment.getTransactionRef() : "");
    failPayload.put("reason", failReason);
    failPayload.put("status", "FAILED");

    outboxService.saveProcessedEvent(
        "PAYMENT",
        order.getOrderCode() != null ? order.getOrderCode() : String.valueOf(order.getOrderId()),
        "PaymentFailed",
        KafkaTopics.PAYMENT_EVENTS,
        failPayload);

    return SimulateCallbackResponse.builder()
        .paymentId(payment.getPaymentId())
        .transactionRef(payment.getTransactionRef())
        .status(PaymentStatus.FAILED.name())
        .orderId(order.getOrderId())
        .orderCode(order.getOrderCode())
        .orderPaymentStatus("FAILED")
        .paidAt(null)
        .message(
            "Đã ghi nhận thanh toán thất bại. Đơn hàng đã được hủy và tồn kho đã được giải phóng.")
        .build();
  }

  /** API 10.2: mô phỏng callback xác nhận thanh toán. */
  @Transactional
  public SimulateCallbackResponse simulateCallback(SimulateCallbackRequest request) {
    securityHelper.authenticateAdmin();
    Payment payment =
        paymentRepository
            .findByTransactionRef(request.getTransactionRef())
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.INVALID_REQUEST, "Không tìm thấy giao dịch thanh toán."));

    Order order = null;
    if (payment.getOrder() != null && payment.getOrder().getOrderId() != null) {
      order =
          orderRepository
              .findByIdForUpdate(payment.getOrder().getOrderId())
              .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
    }

    if (PaymentStatus.CANCELLED.name().equalsIgnoreCase(payment.getStatus())
        || PaymentStatus.EXPIRED.name().equalsIgnoreCase(payment.getStatus())
        || PaymentStatus.SUCCESS.name().equalsIgnoreCase(payment.getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Giao dịch đã hoàn tất, bị hủy hoặc hết hạn, không thể xử lý callback.");
    }

    if (order != null
        && ("CANCELLED".equalsIgnoreCase(order.getStatus())
            || "REFUNDED".equalsIgnoreCase(order.getStatus()))) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Đơn hàng đã hủy hoặc hoàn tiền, không thể xử lý callback.");
    }

    if (request.getAmount() != null
        && payment.getAmount() != null
        && request.getAmount().compareTo(payment.getAmount()) != 0) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Số tiền callback không khớp giao dịch.");
    }

    boolean success = request.getSuccess() == null || request.getSuccess();
    payment.setStatus(success ? PaymentStatus.SUCCESS.name() : PaymentStatus.FAILED.name());
    if (success) {
      payment.setPaidAt(LocalDateTime.now());
    }
    paymentRepository.save(payment);

    if (order != null) {
      cancelPendingPayments(order.getOrderId(), payment.getPaymentId());
      order.setPaymentStatus(success ? ORDER_PAID : PaymentStatus.FAILED.name());
      if (success && OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(order.getStatus())) {
        orderStateService.transition(
            order,
            OrderStatus.WAITING_CONFIRMATION,
            null,
            "Thanh toán chuyển khoản thành công qua callback ("
                + payment.getTransactionRef()
                + ")");
        order.setStatus(OrderStatus.WAITING_CONFIRMATION.name());
      } else if (!success) {
        String failReason = "Thanh toán không thành công qua callback";
        if (inventoryService != null) {
          inventoryService.releaseStockForOrder(order.getOrderId(), failReason);
        }
        releaseOrderVoucherIfPresent(order);
        order.setCancelReason("Thanh toán thất bại: " + failReason);
        orderStateService.transition(
            order,
            OrderStatus.CANCELLED,
            null,
            "Thanh toán chuyển khoản thất bại qua callback ("
                + payment.getTransactionRef()
                + "). Hệ thống đã tự động hủy đơn và giải phóng tồn kho.");
        order.setStatus(OrderStatus.CANCELLED.name());
        order.setUpdatedAt(LocalDateTime.now());
      }
      orderRepository.save(order);
    }

    return SimulateCallbackResponse.builder()
        .paymentId(payment.getPaymentId())
        .transactionRef(payment.getTransactionRef())
        .status(payment.getStatus())
        .orderId(order != null ? order.getOrderId() : null)
        .orderCode(order != null ? order.getOrderCode() : null)
        .orderPaymentStatus(order != null ? order.getPaymentStatus() : null)
        .paidAt(payment.getPaidAt())
        .message(success ? "Xác nhận thanh toán thành công." : "Đã ghi nhận thanh toán thất bại.")
        .build();
  }

  private void releaseOrderVoucherIfPresent(Order order) {
    if (order == null
        || order.getVoucher() == null
        || order.getVoucher().getVoucherId() == null
        || voucherRepository == null) {
      return;
    }
    voucherRepository.decrementUsedCountAtomic(order.getVoucher().getVoucherId());
  }

  private void validateOrderCanSimulate(Order order) {
    String status = order.getStatus();
    if (OrderStatus.CANCELLED.name().equalsIgnoreCase(status)
        || PaymentStatus.REFUNDED.name().equalsIgnoreCase(status)) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Đơn hàng đã bị hủy hoặc hết hạn thanh toán.");
    }
    if (!OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(status)
        && !OrderStatus.PENDING.name().equalsIgnoreCase(status)) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Đơn hàng không ở trạng thái chờ thanh toán, không thể giả lập.");
    }
    String payStatus = order.getPaymentStatus();
    if (ORDER_PAID.equalsIgnoreCase(payStatus)
        || PaymentStatus.SUCCESS.name().equalsIgnoreCase(payStatus)
        || PaymentStatus.REFUNDED.name().equalsIgnoreCase(payStatus)
        || PaymentStatus.PARTIALLY_REFUNDED.name().equalsIgnoreCase(payStatus)
        || PaymentStatus.CANCELLED.name().equalsIgnoreCase(payStatus)) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Đơn hàng đã thanh toán hoặc đã kết thúc, không thể giả lập.");
    }
  }

  private void cancelPendingPayments(Long orderId, Long excludePaymentId) {
    if (orderId == null) {
      return;
    }
    java.util.List<Payment> payments = paymentRepository.findByOrder_OrderId(orderId);
    if (payments == null || payments.isEmpty()) {
      return;
    }
    for (Payment p : payments) {
      if (excludePaymentId != null && excludePaymentId.equals(p.getPaymentId())) {
        continue;
      }
      if (PaymentStatus.PENDING.name().equalsIgnoreCase(p.getStatus())) {
        p.setStatus(PaymentStatus.CANCELLED.name());
        paymentRepository.save(p);
      }
    }
  }

  private Payment findReusablePending(
      Order order, PaymentMethod method, int expireMinutes, LocalDateTime now) {
    return paymentRepository
        .findFirstByOrder_OrderIdOrderByCreatedAtDesc(order.getOrderId())
        .filter(p -> PaymentStatus.PENDING.name().equalsIgnoreCase(p.getStatus()))
        .filter(p -> method.name().equalsIgnoreCase(p.getPaymentMethod()))
        .filter(
            p ->
                p.getCreatedAt() == null
                    || p.getCreatedAt().isAfter(now.minusMinutes(expireMinutes)))
        .orElse(null);
  }

  private String generateTransactionRef() {
    String ref;
    do {
      ref =
          "PAY"
              + LocalDateTime.now().format(REF_TIME)
              + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    } while (paymentRepository.existsByTransactionRef(ref));
    return ref;
  }
}
