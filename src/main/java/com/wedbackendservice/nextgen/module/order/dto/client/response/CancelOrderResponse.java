package com.wedbackendservice.nextgen.module.order.dto.client.response;

import java.math.BigDecimal;
import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class CancelOrderResponse {
  String orderCode;
  String status;
  String paymentStatus;
  Boolean refundPending;
  BigDecimal refundAmount;
  Boolean cancelledShipment;
  String cancelReason;
  Boolean releasedHoldStock;
  String cancelledAt;
}
