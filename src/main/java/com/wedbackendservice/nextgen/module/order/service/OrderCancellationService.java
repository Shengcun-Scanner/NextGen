package com.wedbackendservice.nextgen.module.order.service;

import com.wedbackendservice.nextgen.core.event.saga.KafkaTopics;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.outbox.service.OutboxService;
import com.wedbackendservice.nextgen.core.realtime.PortalEventPublisher;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.util.DateTimeUtil;
import com.wedbackendservice.nextgen.module.order.dto.client.request.BankInfoRequest;
import com.wedbackendservice.nextgen.module.order.dto.client.request.CancelOrderRequest;
import com.wedbackendservice.nextgen.module.order.dto.client.response.CancelOrderResponse;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.enums.OrderStatus;
import com.wedbackendservice.nextgen.module.order.port.out.inventory.InventoryPort;
import com.wedbackendservice.nextgen.module.order.port.out.notification.NotificationPort;
import com.wedbackendservice.nextgen.module.order.port.out.payment.PaymentPort;
import com.wedbackendservice.nextgen.module.order.port.out.shipment.ShipmentPort;
import com.wedbackendservice.nextgen.module.order.port.out.voucher.VoucherPort;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.payment.enums.PaymentStatus;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderCancellationService {

  private final SecurityHelper securityHelper;
  private final OrderRepository orderRepository;
  private final PaymentPort paymentPort;
  private final VoucherPort voucherPort;
  private final NotificationPort notificationPort;
  private final InventoryPort inventoryPort;
  private final ShipmentPort shipmentPort;
  private final OrderStateService orderStateService;
  private final OrderExpirationService orderExpirationService;
  private final OutboxService outboxService;
  private final Clock clock;

  @Autowired(required = false)
  private PortalEventPublisher portalEventPublisher;

  @Value("${payment.bank-transfer.expire-minutes:30}")
  private int paymentExpireMinutes = 30;

  @Transactional
  public CancelOrderResponse cancelOrder(String orderCode, CancelOrderRequest request) {
    User currentUser = securityHelper.getCurrentUser();

    Order order =
        orderRepository
            .findByOrderCodeForUpdate(orderCode.trim())
            .or(() -> orderRepository.findByOrderCode(orderCode.trim()))
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_ORDER_NOT_FOUND,
                        "Không tìm thấy đơn hàng có mã " + orderCode + "!"));

    boolean isStaffOrAdmin =
        currentUser.getRole() == Role.ADMIN || currentUser.getRole() == Role.STAFF;
    if (!isStaffOrAdmin && !order.getUser().getUserId().equals(currentUser.getUserId())) {
      throw new AppException(
          ErrorCode.FORBIDDEN, "Bạn không có quyền hủy đơn hàng của người khác!");
    }

    String currentStatus = order.getStatus();
    boolean canCancelStatus =
        OrderStatus.WAITING_CONFIRMATION.name().equalsIgnoreCase(currentStatus)
            || OrderStatus.PENDING_PAYMENT.name().equalsIgnoreCase(currentStatus)
            || OrderStatus.PENDING.name().equalsIgnoreCase(currentStatus)
            || OrderStatus.CONFIRMED.name().equalsIgnoreCase(currentStatus)
            || OrderStatus.PREPARING.name().equalsIgnoreCase(currentStatus);
    if (!canCancelStatus) {
      throw new AppException(
          ErrorCode.ERR_ORDER_CANNOT_CANCEL,
          "Không thể hủy đơn hàng sau khi đã bàn giao vận chuyển (đã lấy hàng / đang giao / đã giao)!");
    }

    LocalDateTime now = LocalDateTime.now(clock);
    String reason =
        (request != null && org.springframework.util.StringUtils.hasText(request.getReason()))
            ? request.getReason().trim()
            : "Khách hàng yêu cầu hủy đơn";

    // Hủy vận đơn đi kèm nếu đơn đã được xác nhận / đang chuẩn bị hàng (chưa xuất kho giao shipper)
    boolean shipmentCancelled = false;
    if ((OrderStatus.CONFIRMED.name().equalsIgnoreCase(currentStatus)
            || OrderStatus.PREPARING.name().equalsIgnoreCase(currentStatus))
        && shipmentPort != null) {
      shipmentCancelled = shipmentPort.cancelShipment(order.getOrderId(), reason);
    }

    // Rollback giải phóng tồn giữ chỗ via InventoryPort
    boolean stockReleased = inventoryPort.releaseStockForOrder(order.getOrderId(), reason);

    // Hoàn trả lượt sử dụng voucher nếu có via VoucherPort
    if (order.getVoucher() != null) {
      voucherPort.releaseVoucher(order.getVoucher().getVoucherId());
    }

    // Cập nhật trạng thái Payment sang CANCELLED hoặc REFUND_PENDING nếu đã thanh toán / khách báo
    // đã chuyển via PaymentPort
    boolean needRefund =
        "PAID".equalsIgnoreCase(order.getPaymentStatus())
            || PaymentStatus.SUCCESS.name().equalsIgnoreCase(order.getPaymentStatus())
            || "CUSTOMER_NOTIFIED".equalsIgnoreCase(order.getPaymentStatus())
            || PaymentStatus.CUSTOMER_NOTIFIED.name().equalsIgnoreCase(order.getPaymentStatus());

    if (needRefund) {
      BankInfoRequest bankInfo = request != null ? request.getBankInfo() : null;
      if (bankInfo != null) {
        if (org.springframework.util.StringUtils.hasText(bankInfo.getBankName())) {
          order.setRefundBankName(bankInfo.getBankName().trim());
        }
        if (org.springframework.util.StringUtils.hasText(bankInfo.getAccountNumber())) {
          order.setRefundAccountNumber(bankInfo.getAccountNumber().trim());
        }
        if (org.springframework.util.StringUtils.hasText(bankInfo.getAccountHolder())) {
          order.setRefundAccountHolder(bankInfo.getAccountHolder().trim());
        }
      }
      paymentPort.updatePaymentStatus(order.getOrderId(), PaymentStatus.REFUND_PENDING.name());
      order.setPaymentStatus(PaymentStatus.REFUND_PENDING.name());
    } else {
      paymentPort.updatePaymentStatus(order.getOrderId(), PaymentStatus.CANCELLED.name());
      order.setPaymentStatus(PaymentStatus.CANCELLED.name());
    }

    // Cập nhật đơn hàng qua OrderStateService
    order.setCancelReason(reason);
    StringBuilder historyNote = new StringBuilder("Hủy đơn hàng: ").append(reason);
    if (shipmentCancelled) {
      historyNote.append(" (Đã hủy vận đơn đi kèm)");
    }
    if (needRefund) {
      historyNote.append(" (Đã tạo yêu cầu hoàn tiền REFUND_PENDING)");
    }
    orderStateService.transition(order, OrderStatus.CANCELLED, currentUser, historyNote.toString());
    orderRepository.save(order);

    // Phát Outbox Event OrderCancelled / RefundRequested (Notification xử lý bất đồng bộ qua Kafka)
    Map<String, Object> cancelPayload = new HashMap<>();
    cancelPayload.put("eventId", UUID.randomUUID().toString());
    cancelPayload.put("orderId", order.getOrderId());
    cancelPayload.put("orderCode", order.getOrderCode() != null ? order.getOrderCode() : "");
    cancelPayload.put("userId", order.getUser() != null ? order.getUser().getUserId() : null);
    cancelPayload.put("cancelReason", reason);
    cancelPayload.put("refundPending", needRefund);
    cancelPayload.put("refundAmount", needRefund ? order.getFinalTotal() : BigDecimal.ZERO);
    cancelPayload.put("refundRequestedAt", DateTimeUtil.formatIsoInstant(now));
    cancelPayload.put(
        "cancelledBy", currentUser.getEmail() != null ? currentUser.getEmail() : "USER");
    outboxService.saveEvent(
        "ORDER",
        order.getOrderCode() != null ? order.getOrderCode() : String.valueOf(order.getOrderId()),
        needRefund ? "RefundRequested" : "OrderCancelled",
        KafkaTopics.ORDER_CANCELLED,
        cancelPayload);

    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "ORDERS",
          needRefund ? "ORDER_CANCELLED_REFUND" : "ORDER_CANCELLED",
          order.getOrderCode(),
          needRefund
              ? "Đơn #" + order.getOrderCode() + " đã hủy và đang chờ hoàn tiền"
              : "Đơn #" + order.getOrderCode() + " vừa được hủy");
    }

    return CancelOrderResponse.builder()
        .orderCode(order.getOrderCode())
        .status(OrderStatus.CANCELLED.name())
        .paymentStatus(order.getPaymentStatus())
        .refundPending(needRefund)
        .refundAmount(needRefund ? order.getFinalTotal() : BigDecimal.ZERO)
        .cancelledShipment(shipmentCancelled)
        .cancelReason(reason)
        .releasedHoldStock(stockReleased)
        .cancelledAt(DateTimeUtil.formatIsoInstant(now))
        .build();
  }

  public int cancelExpiredOrders() {
    int expireMins = paymentExpireMinutes > 0 ? paymentExpireMinutes : 30;
    LocalDateTime expiredBefore = LocalDateTime.now(clock).minusMinutes(expireMins);
    java.util.List<Order> expiredOrders = orderRepository.findExpiredPendingOrders(expiredBefore);
    if (expiredOrders.isEmpty()) {
      return 0;
    }

    int successCount = 0;
    for (Order order : expiredOrders) {
      try {
        boolean cancelled =
            orderExpirationService.cancelSingleExpiredOrder(order.getOrderId(), expireMins);
        if (cancelled) {
          successCount++;
        }
      } catch (Exception ex) {
        log.error(
            "Lỗi khi hủy đơn hàng hết hạn ID {}: {}", order.getOrderId(), ex.getMessage(), ex);
      }
    }
    return successCount;
  }

  public boolean expireOrderIfOverdue(String orderCode) {
    if (orderExpirationService == null) {
      return false;
    }
    int expireMins = paymentExpireMinutes > 0 ? paymentExpireMinutes : 30;
    return orderExpirationService.expireIfOverdueByCode(orderCode, expireMins);
  }
}
