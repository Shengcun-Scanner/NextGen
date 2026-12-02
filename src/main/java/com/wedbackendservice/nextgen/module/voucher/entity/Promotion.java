package com.wedbackendservice.nextgen.module.voucher.entity;

import com.wedbackendservice.nextgen.module.user.entity.User;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "promotions")
@EntityListeners(AuditingEntityListener.class)
@FieldDefaults(level = AccessLevel.PRIVATE)
public class Promotion {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  Long promotionId;

  @ManyToOne(fetch = FetchType.LAZY)
  User createdBy;

  String promotionName;
  String description;
  String discountType;
  BigDecimal discountValue;
  LocalDateTime startDate;
  LocalDateTime endDate;

  String status;

  @Builder.Default Boolean isActive = true;

  @CreatedDate LocalDateTime createdAt;

  @LastModifiedDate LocalDateTime updatedAt;

  public String getName() {
    return promotionName != null ? promotionName : "";
  }

  public void setName(String name) {
    this.promotionName = name;
  }

  public LocalDateTime getStartAt() {
    return startDate;
  }

  public void setStartAt(LocalDateTime startAt) {
    this.startDate = startAt;
  }

  public LocalDateTime getEndAt() {
    return endDate;
  }

  public void setEndAt(LocalDateTime endAt) {
    this.endDate = endAt;
  }

  public String resolveStatus(LocalDateTime now) {
    LocalDateTime effectiveNow = now != null ? now : LocalDateTime.now();
    boolean manuallyPaused =
        com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.PAUSED
                .name()
                .equalsIgnoreCase(status)
            || (Boolean.FALSE.equals(isActive)
                && !com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.ENDED
                    .name()
                    .equalsIgnoreCase(status));
    if (manuallyPaused) {
      return com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.PAUSED.name();
    }
    if (com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.ENDED
            .name()
            .equalsIgnoreCase(status)
        || (endDate != null && effectiveNow.isAfter(endDate))) {
      return com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.ENDED.name();
    }
    if (startDate != null && effectiveNow.isBefore(startDate)) {
      return com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.UPCOMING.name();
    }
    return com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus.ACTIVE.name();
  }
}
