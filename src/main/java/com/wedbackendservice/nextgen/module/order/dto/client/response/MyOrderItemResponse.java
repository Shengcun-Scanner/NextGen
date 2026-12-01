package com.wedbackendservice.nextgen.module.order.dto.client.response;

import java.math.BigDecimal;
import java.util.List;
import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class MyOrderItemResponse {
  Long orderId;
  String orderCode;
  String status;
  String recipientName;
  String recipientPhone;
  String shippingAddress;
  String note;
  BigDecimal subtotal;
  BigDecimal voucherDiscount;
  BigDecimal shippingFee;
  BigDecimal totalAmount;
  String paymentMethod;
  String paymentStatus;
  String paymentDeadline;
  Long remainingSeconds;
  String carrier;
  String trackingCode;
  String cancelReason;
  String refundBankName;
  String refundAccountNumber;
  String refundAccountHolder;
  String refundTransactionRef;
  String refundedAt;
  Long returnId;
  String returnStatus;
  String returnReason;
  String returnRejectReason;
  String returnInspectionResult;
  BigDecimal returnRefundAmount;
  String createdAt;
  String updatedAt;
  String completedAt;
  List<OrderItemResponse> items;
  List<OrderStatusHistoryResponse> statusHistory;
}
