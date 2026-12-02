package com.wedbackendservice.nextgen.module.order.service;

import com.wedbackendservice.nextgen.core.event.saga.KafkaTopics;
import com.wedbackendservice.nextgen.core.event.saga.PaymentResultEvent;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.core.realtime.PortalEventPublisher;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.util.DateTimeUtil;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.order.dto.client.response.OrderDetailResponse;
import com.wedbackendservice.nextgen.module.order.dto.client.response.ShipmentDetailResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.request.ConfirmOrderRequest;
import com.wedbackendservice.nextgen.module.order.dto.portal.request.PackExportOrderRequest;
import com.wedbackendservice.nextgen.module.order.dto.portal.request.ResolveRefundRequest;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.ConfirmOrderResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.ExportedItemResponse;
import com.wedbackendservice.nextgen.module.order.dto.portal.response.PackExportOrderResponse;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.enums.OrderStatus;
import com.wedbackendservice.nextgen.module.order.port.out.inventory.InventoryPort;
import com.wedbackendservice.nextgen.module.order.port.out.notification.NotificationPort;
import com.wedbackendservice.nextgen.module.order.port.out.payment.PaymentInfoDto;
import com.wedbackendservice.nextgen.module.order.port.out.payment.PaymentPort;
import com.wedbackendservice.nextgen.module.order.port.out.shipment.CreateShipmentCommand;
import com.wedbackendservice.nextgen.module.order.port.out.shipment.ShipmentInfoDto;
import com.wedbackendservice.nextgen.module.order.port.out.shipment.ShipmentPort;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.payment.enums.PaymentStatus;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderFulfillmentService {

  private final SecurityHelper securityHelper;
  private final OrderRepository orderRepository;
  private final ShipmentPort shipmentPort;
  private final PaymentPort paymentPort;
  private final NotificationPort notificationPort;
  private final AuditLogRepository auditLogRepository;
  private final OrderStateService orderStateService;
  private final InventoryPort inventoryPort;
  private final OrdersQueryService ordersQueryService;
  private final OutboxService outboxService;
  private final Clock clock;

  @Autowired(required = false)
  private PortalEventPublisher portalEventPublisher;

  @Value("${payment.bank-transfer.expire-minutes:30}")
  private int paymentExpireMinutes = 30;

  @Transactional
  public ConfirmOrderResponse confirmOrder(Long id, ConfirmOrderRequest request) {
    User operator = securityHelper.getCurrentUser();

    Order order =
        orderRepository
            .findByIdForUpdate(id)
            .or(() -> orderRepository.findById(id))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND, "Không tìm thấy đơn hàng ID " + id + "!"));

    String currentStatus = order.getStatus();
    if (!OrderStatus.WAITING_CONFIRMATION.name().equalsIgnoreCase(currentStatus)) {
      throw new AppException(
          ErrorCode.ERR_ORDER_INVALID_STATE,
          "Chỉ có thể xác nhận đơn hàng đang ở trạng thái Chờ xác nhận (WAITING_CONFIRMATION)!");
    }

    LocalDateTime now = LocalDateTime.now(clock);

    String orderCode =
        order.getOrderCode() != null ? order.getOrderCode() : ("#" + order.getOrderId());
    String confirmNote =
        StringUtils.hasText(request.getNote())
            ? request.getNote()
            : "Duyệt xác nhận đơn hàng "
                + orderCode
                + " thành công và tạo vận đơn vận chuyển ("
                + request.getCarrier().trim()
                + ")";
    orderStateService.transition(order, OrderStatus.CONFIRMED, operator, confirmNote);
    orderRepository.save(order);

    // Sinh mã tracking vận đơn theo hãng vận chuyển: [PREFIX]-YYYYMMDD-OrderId
    String dateStr = LocalDate.now(clock).format(DateTimeFormatter.ofPattern("yyyyMMdd"));
    String carrierPrefix = resolveCarrierPrefix(request.getCarrier());
    String trackingCode = carrierPrefix + dateStr + order.getOrderId();

    BigDecimal codAmt =
        "COD".equalsIgnoreCase(order.getPaymentMethod()) ? order.getFinalTotal() : BigDecimal.ZERO;

    CreateShipmentCommand cmd =
        CreateShipmentCommand.builder()
            .order(order)
            .carrierName(request.getCarrier().trim())
            .trackingCode(trackingCode)
            .recipientName(order.getRecipientName())
            .recipientPhone(order.getRecipientPhone())
            .shippingAddress(order.getShippingAddress())
            .codAmount(codAmt)
            .notes(request.getNote())
            .updatedBy(operator)
            .build();
    ShipmentInfoDto savedShipment = shipmentPort.createShipment(cmd);

    // Ghi Audit Log
    auditLogRepository.log(
        operator,
        "CONFIRM_ORDER",
        "Orders",
        order.getOrderId(),
        "status: " + currentStatus,
        "status: CONFIRMED, tracking: " + trackingCode);

    // Ghi nhận sự kiện xác nhận đơn hàng vào outbox_events để publish Kafka (Notification bất đồng bộ)
    Map<String, Object> confirmPayload = new HashMap<>();
    confirmPayload.put("eventId", UUID.randomUUID().toString());
    confirmPayload.put("orderId", order.getOrderId());
    confirmPayload.put("orderCode", order.getOrderCode() != null ? order.getOrderCode() : "");
    confirmPayload.put("userId", order.getUser() != null ? order.getUser().getUserId() : null);
    confirmPayload.put("trackingCode", trackingCode);
    confirmPayload.put("status", "CONFIRMED");
    confirmPayload.put("carrier", request.getCarrier().trim());
    confirmPayload.put(
        "confirmedBy",
        operator.getFullName() != null
            ? operator.getFullName()
            : (operator.getEmail() != null ? operator.getEmail() : "ADMIN"));

    outboxService.saveEvent(
        "ORDER",
        order.getOrderCode() != null ? order.getOrderCode() : String.valueOf(order.getOrderId()),
        "OrderConfirmed",
        KafkaTopics.ORDER_CONFIRMED,
        confirmPayload);

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "ORDER_CONFIRMED",
          order.getOrderCode(),
          "Đơn #" + order.getOrderCode() + " đã được xác nhận và tạo vận đơn");
    }

    String confirmedByName =
        operator.getFullName() != null
            ? operator.getFullName()
                + " ("
                + (operator.getRole() != null ? operator.getRole().name() : "Nhân viên")
                + ")"
            : "Nhân viên";

    ShipmentDetailResponse shipmentDetail =
        ShipmentDetailResponse.builder()
            .shipmentId(savedShipment.getShipmentId())
            .trackingCode(savedShipment.getTrackingNumber())
            .carrier(savedShipment.getCarrierName())
            .status(savedShipment.getShippingStatus())
            .recipientName(savedShipment.getRecipientName())
            .recipientPhone(savedShipment.getRecipientPhone())
            .codAmount(savedShipment.getCodAmount())
            .build();

    return ConfirmOrderResponse.builder()
        .orderId(order.getOrderId())
        .orderCode(order.getOrderCode())
        .orderStatus("CONFIRMED")
        .formCode("MB02")
        .shipment(shipmentDetail)
        .confirmedBy(confirmedByName)
        .confirmedAt(DateTimeUtil.formatIsoInstant(now))
        .build();
  }

  @Transactional
  public OrderDetailResponse prepareOrder(Long id) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    Order order =
        orderRepository
            .findByIdForUpdate(id)
            .or(() -> orderRepository.findById(id))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND, "Không tìm thấy đơn hàng ID " + id + "!"));

    String currentStatus = order.getStatus();
    if (!OrderStatus.CONFIRMED.name().equalsIgnoreCase(currentStatus)) {
      throw new AppException(
          ErrorCode.ERR_ORDER_INVALID_STATE,
          "Chỉ có thể chuẩn bị hàng cho đơn hàng đang ở trạng thái Đã xác nhận (CONFIRMED)!");
    }

    orderStateService.transition(
        order,
        OrderStatus.PREPARING,
        operator,
        "Nhân viên kho bắt đầu đóng gói kiện hàng cho đơn " + order.getOrderCode());
    orderRepository.save(order);

    auditLogRepository.log(
        operator,
        "PREPARE_ORDER",
        "Orders",
        order.getOrderId(),
        "status: " + currentStatus,
        "status: PREPARING");

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "ORDER_PREPARING",
          order.getOrderCode(),
          "Đơn #" + order.getOrderCode() + " đã chuyển sang Đang chuẩn bị hàng");
    }

    return ordersQueryService.getOrderDetail(order.getOrderCode());
  }

  @Transactional
  public PackExportOrderResponse packAndExportOrder(Long id, PackExportOrderRequest request) {
    if (request == null) {
      request = new PackExportOrderRequest();
    }
    User operator = securityHelper.authenticateStaffOrAdmin();

    Order order =
        orderRepository
            .findByIdForUpdate(id)
            .or(() -> orderRepository.findById(id))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND, "Không tìm thấy đơn hàng ID " + id + "!"));

    String currentStatus = order.getStatus();
    if (!OrderStatus.CONFIRMED.name().equalsIgnoreCase(currentStatus)
        && !OrderStatus.PREPARING.name().equalsIgnoreCase(currentStatus)
        && !OrderStatus.PICKED_UP.name().equalsIgnoreCase(currentStatus)) {
      throw new AppException(
          ErrorCode.ERR_ORDER_NOT_CONFIRMED,
          "Đơn hàng phải được duyệt xác nhận (CONFIRMED) trước khi thực hiện xuất kho MB03!");
    }

    LocalDateTime now = LocalDateTime.now(clock);

    // Xuất kho vật lý MB03 nguyên tử via InventoryPort
    List<ExportedItemResponse> exportedItems =
        inventoryPort.exportStockForOrderWithDetails(
            order.getOrderId(), operator, request.getExportNote());
    if (exportedItems == null || exportedItems.isEmpty()) {
      throw new AppException(
          ErrorCode.ERR_STOCK_INSUFFICIENT, "Xuất kho không thành công do thiếu tồn kho vật lý!");
    }

    // Cập nhật trạng thái đơn sang SHIPPING qua OrderStateService
    String exportHistoryNote =
        "Đóng gói & Xuất kho MB03, bàn giao đơn vị vận chuyển"
            + (StringUtils.hasText(request.getAssignedShipper())
                ? " (Tài xế: " + request.getAssignedShipper() + ")"
                : "");
    orderStateService.transition(order, OrderStatus.SHIPPING, operator, exportHistoryNote);
    orderRepository.save(order);

    // Cập nhật trạng thái vận đơn via ShipmentPort
    ShipmentInfoDto savedShipment =
        shipmentPort.markShipped(
            order.getOrderId(), request.getAssignedShipper(), request.getExportNote(), now);

    // Ghi Audit Log
    auditLogRepository.log(
        operator,
        "PACK_EXPORT_ORDER",
        "Orders",
        order.getOrderId(),
        "status: " + currentStatus,
        "status: SHIPPING, form: MB03");

    // Gửi thông báo đóng gói & xuất kho cho khách hàng via NotificationPort
    if (order.getUser() != null) {
      notificationPort.sendNotification(
          order.getUser().getUserId(),
          order.getOrderId(),
          "Đơn hàng đang được giao",
          "Kiện hàng "
              + order.getOrderCode()
              + " đã xuất kho (MB03) và đang trên đường giao đến bạn.");
    }

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "ORDER_SHIPPING",
          order.getOrderCode(),
          "Đơn #" + order.getOrderCode() + " đã xuất kho bàn giao vận chuyển");
    }

    String exportedByName =
        operator.getFullName() != null
            ? operator.getFullName()
                + " ("
                + (operator.getRole() != null ? operator.getRole().name() : "Thủ kho")
                + ")"
            : "Thủ kho";

    ShipmentDetailResponse shipmentDetail =
        ShipmentDetailResponse.builder()
            .shipmentId(savedShipment.getShipmentId())
            .trackingCode(savedShipment.getTrackingNumber())
            .carrier(savedShipment.getCarrierName())
            .status(savedShipment.getShippingStatus())
            .recipientName(savedShipment.getRecipientName())
            .recipientPhone(savedShipment.getRecipientPhone())
            .codAmount(savedShipment.getCodAmount())
            .build();

    return PackExportOrderResponse.builder()
        .orderId(order.getOrderId())
        .orderCode(order.getOrderCode())
        .orderStatus("SHIPPING")
        .formCode("MB03")
        .inventoryDeducted(true)
        .exportedItems(exportedItems)
        .shipment(shipmentDetail)
        .exportedBy(exportedByName)
        .exportedAt(DateTimeUtil.formatIsoInstant(now))
        .build();
  }

  @Transactional
  public OrderDetailResponse confirmOrderPayment(Long orderId, String note) {
    User operator = securityHelper.getCurrentUser();
    if (operator.getRole() != Role.ADMIN && operator.getRole() != Role.STAFF) {
      throw new AppException(
          ErrorCode.FORBIDDEN,
          "Chỉ quản trị viên hoặc nhân viên mới có quyền xác nhận thanh toán!");
    }

    Order order =
        orderRepository
            .findByIdForUpdate(orderId)
            .or(() -> orderRepository.findById(orderId))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND,
                        "Không tìm thấy đơn hàng ID " + orderId + "!"));

    if (!OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(order.getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Không thể xác nhận thanh toán vì đơn hàng đang ở trạng thái " + order.getStatus() + "!");
    }

    Optional<PaymentInfoDto> paymentOpt = paymentPort.getLatestPayment(orderId);
    if (paymentOpt.isPresent()
        && PaymentStatus.SUCCESS.name().equalsIgnoreCase(paymentOpt.get().getStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Giao dịch thanh toán này đã được xác nhận thành công trước đó!");
    }

    LocalDateTime now = LocalDateTime.now(clock);
    order.setPaymentStatus("PAID");
    String noteText =
        StringUtils.hasText(note)
            ? note.trim()
            : "Nhân viên xác nhận đã nhận tiền chuyển khoản ngân hàng";
    orderStateService.transition(order, OrderStatus.WAITING_CONFIRMATION, operator, noteText);
    Order updated = orderRepository.save(order);

    String txRef =
        paymentOpt
            .map(PaymentInfoDto::getTransactionRef)
            .filter(StringUtils::hasText)
            .orElseGet(
                () ->
                    "TXN-"
                        + System.currentTimeMillis()
                        + "-"
                        + ThreadLocalRandom.current().nextInt(1000, 9999));
    paymentPort.confirmPaymentSuccess(
        updated.getOrderId(), updated.getFinalTotal(), txRef, now, "SIMULATED_QR", "BANK_TRANSFER");

    try {
      auditLogRepository.log(
          operator,
          "CONFIRM_PAYMENT",
          "Orders",
          orderId,
          "paymentStatus: UNPAID",
          "paymentStatus: PAID");
    } catch (Exception e) {
      log.warn("Không thể ghi audit log confirmOrderPayment: {}", e.getMessage());
    }

    outboxService.saveEvent(
        "PAYMENT",
        updated.getOrderCode(),
        "PaymentSucceeded",
        KafkaTopics.PAYMENT_EVENTS,
        PaymentResultEvent.builder()
            .orderId(updated.getOrderId())
            .orderCode(updated.getOrderCode())
            .success(true)
            .paymentMethod("BANK_TRANSFER")
            .amount(updated.getFinalTotal())
            .transactionRef(txRef)
            .message("Thanh toán chuyển khoản đã được nhân viên xác nhận thành công")
            .build());

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "PAYMENT_CONFIRMED",
          updated.getOrderCode(),
          "Đơn #" + updated.getOrderCode() + " đã được xác nhận thanh toán");
    }

    return ordersQueryService.getOrderDetail(updated.getOrderCode());
  }

  @Transactional
  public OrderDetailResponse customerNotifyPayment(Long orderId, String note) {
    User currentUser = securityHelper.getCurrentUser();
    Order order =
        orderRepository
            .findByIdForUpdate(orderId)
            .or(() -> orderRepository.findById(orderId))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND,
                        "Không tìm thấy đơn hàng ID " + orderId + "!"));

    if (order.getUser() == null || !order.getUser().getUserId().equals(currentUser.getUserId())) {
      throw new AppException(
          ErrorCode.FORBIDDEN, "Chỉ chủ sở hữu đơn hàng mới có thể gửi thông báo chuyển khoản!");
    }

    if (!OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(order.getStatus())
        || !"BANK_TRANSFER".equalsIgnoreCase(order.getPaymentMethod())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Đơn hàng không thuộc diện chờ chuyển khoản ngân hàng!");
    }

    LocalDateTime now = LocalDateTime.now(clock);
    int expireMins = paymentExpireMinutes > 0 ? paymentExpireMinutes : 30;
    if (order.getCreatedAt() != null
        && !"PAID".equalsIgnoreCase(order.getPaymentStatus())
        && !"CUSTOMER_NOTIFIED".equalsIgnoreCase(order.getPaymentStatus())
        && !now.isBefore(order.getCreatedAt().plusMinutes(expireMins))) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Mã QR đã hết thời hạn thanh toán (" + expireMins + " phút). Không thể xác nhận chuyển khoản!");
    }

    if (!"PAID".equalsIgnoreCase(order.getPaymentStatus())) {
      order.setPaymentStatus("CUSTOMER_NOTIFIED");
      order.setUpdatedAt(LocalDateTime.now(clock));
      orderRepository.save(order);

      paymentPort.updatePaymentStatus(orderId, "CUSTOMER_NOTIFIED");
    }

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "PAYMENT_CUSTOMER_NOTIFIED",
          order.getOrderCode(),
          "Khách vừa báo đã chuyển khoản QR cho đơn #" + order.getOrderCode());
    }

    return ordersQueryService.getOrderDetail(order.getOrderCode());
  }

  @Transactional
  public OrderDetailResponse resolveOrderRefund(Long orderId, ResolveRefundRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    Order order =
        orderRepository
            .findByIdForUpdate(orderId)
            .or(() -> orderRepository.findById(orderId))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND,
                        "Không tìm thấy đơn hàng ID " + orderId + "!"));

    if (!PaymentStatus.REFUND_PENDING.name().equalsIgnoreCase(order.getPaymentStatus())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Chỉ có thể xử lý hoàn tiền cho đơn hàng đang ở trạng thái Chờ hoàn tiền (REFUND_PENDING)!");
    }

    boolean approved = request == null || request.getApproved() == null || request.getApproved();
    LocalDateTime now = LocalDateTime.now(clock);
    String note =
        request != null && StringUtils.hasText(request.getNote()) ? request.getNote().trim() : null;

    if (approved) {
      String txRef =
          (request != null && StringUtils.hasText(request.getTransactionRef()))
              ? request.getTransactionRef().trim()
              : "REFUND-" + order.getOrderCode() + "-" + System.currentTimeMillis();
      order.setPaymentStatus(PaymentStatus.REFUNDED.name());
      order.setRefundTransactionRef(txRef);
      order.setRefundedAt(now);
      String historyMsg =
          "Hoàn tiền thành công (Mã GD: " + txRef + ")" + (note != null ? " — " + note : "");
      orderStateService.recordNote(order, operator, historyMsg);
      orderRepository.save(order);

      paymentPort.completeRefund(orderId, txRef, now);

      try {
        auditLogRepository.log(
            operator,
            "RESOLVE_REFUND_APPROVED",
            "Orders",
            orderId,
            "paymentStatus: REFUND_PENDING",
            "paymentStatus: REFUNDED, txRef: " + txRef);
      } catch (Exception e) {
        log.warn("Không thể ghi audit log resolveOrderRefund: {}", e.getMessage());
      }

      if (order.getUser() != null) {
        notificationPort.sendNotification(
            order.getUser().getUserId(),
            order.getOrderId(),
            "Đã hoàn tiền đơn hàng " + order.getOrderCode(),
            "Số tiền "
                + order.getFinalTotal()
                + "đ của đơn "
                + order.getOrderCode()
                + " đã được chuyển khoản hoàn lại (Mã GD: "
                + txRef
                + ").");
      }
    } else {
      order.setPaymentStatus(PaymentStatus.CANCELLED.name());
      String historyMsg =
          "Đóng yêu cầu hoàn tiền (Chưa ghi nhận tiền chuyển khoản vào hệ thống)"
              + (note != null ? " — " + note : "");
      orderStateService.recordNote(order, operator, historyMsg);
      orderRepository.save(order);

      paymentPort.updatePaymentStatus(orderId, PaymentStatus.CANCELLED.name());

      try {
        auditLogRepository.log(
            operator,
            "RESOLVE_REFUND_REJECTED",
            "Orders",
            orderId,
            "paymentStatus: REFUND_PENDING",
            "paymentStatus: CANCELLED");
      } catch (Exception e) {
        log.warn("Không thể ghi audit log resolveOrderRefund: {}", e.getMessage());
      }

      if (order.getUser() != null) {
        notificationPort.sendNotification(
            order.getUser().getUserId(),
            order.getOrderId(),
            "Đóng yêu cầu hoàn tiền đơn " + order.getOrderCode(),
            "Yêu cầu hoàn tiền đơn "
                + order.getOrderCode()
                + " đã được đóng do hệ thống đối soát chưa ghi nhận giao dịch chuyển khoản.");
      }
    }

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          "REFUND_RESOLVED",
          order.getOrderCode(),
          approved
              ? "Đã xác nhận hoàn tiền đơn #" + order.getOrderCode()
              : "Đã đóng yêu cầu hoàn tiền đơn #" + order.getOrderCode());
    }

    return ordersQueryService.getOrderDetail(order.getOrderCode());
  }

  private String resolveCarrierPrefix(String carrier) {
    if (!StringUtils.hasText(carrier)) return "GHN-";
    String c = carrier.trim().toUpperCase();
    if (c.contains("GHTK") || c.contains("TIẾT KIỆM") || c.contains("TIET KIEM")) return "GHTK-";
    if (c.contains("VIETTEL") || c.contains("VTP")) return "VTP-";
    if (c.contains("VNPOST") || c.contains("EMS") || c.contains("BƯU ĐIỆN")) return "VNPOST-";
    if (c.contains("J&T") || c.contains("JT")) return "JT-";
    if (c.contains("GHN") || c.contains("NHANH")) return "GHN-";
    String sanitized = c.replaceAll("[^A-Z0-9]", "");
    return (sanitized.isEmpty() ? "GHN" : sanitized) + "-";
  }
}
