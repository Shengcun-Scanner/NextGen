package com.wedbackendservice.nextgen.module.voucher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.order.adapter.out.persistence.VoucherPersistenceAdapter;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.voucher.dto.client.request.ApplyVoucherRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.client.response.ApplyVoucherResponse;
import com.wedbackendservice.nextgen.module.voucher.entity.Voucher;
import com.wedbackendservice.nextgen.module.voucher.repository.VoucherRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class VouchersServiceTest {

  @Mock private SecurityHelper securityHelper;
  @Mock private VoucherRepository voucherRepository;
  @Mock private AuditLogRepository auditLogRepository;

  @InjectMocks private VouchersService vouchersService;
  @InjectMocks private VoucherPersistenceAdapter voucherPersistenceAdapter;

  @BeforeEach
  void setUp() {
    org.mockito.Mockito.lenient()
        .when(securityHelper.getCurrentUser())
        .thenReturn(User.builder().userId(1L).build());
  }

  private Voucher.VoucherBuilder baseVoucher() {
    LocalDateTime now = LocalDateTime.now();
    return Voucher.builder()
        .voucherId(1L)
        .voucherCode("SALE10")
        .discountType("PERCENT")
        .discountValue(BigDecimal.valueOf(10))
        .maxDiscountAmount(BigDecimal.valueOf(100_000))
        .minOrderValue(BigDecimal.valueOf(500_000))
        .usageLimit(10)
        .usedCount(2)
        .isActive(true)
        .startDate(now.minusDays(1))
        .endDate(now.plusDays(1));
  }

  @Test
  void applyVoucher_capsDiscountAtMaxDiscount() {
    Voucher voucher = baseVoucher().build();
    when(voucherRepository.findByVoucherCodeIgnoreCase("SALE10")).thenReturn(Optional.of(voucher));

    ApplyVoucherResponse res =
        vouchersService.applyVoucher(
            ApplyVoucherRequest.builder()
                .code("SALE10")
                .subtotal(BigDecimal.valueOf(2_000_000))
                .build());

    assertThat(res.getDiscountAmount()).isEqualByComparingTo(BigDecimal.valueOf(100_000));
    assertThat(res.getFinalSubtotal()).isEqualByComparingTo(BigDecimal.valueOf(1_900_000));
  }

  @Test
  void applyVoucher_throwsWhenBelowMinOrderValue() {
    Voucher voucher = baseVoucher().build();
    when(voucherRepository.findByVoucherCodeIgnoreCase("SALE10")).thenReturn(Optional.of(voucher));

    assertThatThrownBy(
            () ->
                vouchersService.applyVoucher(
                    ApplyVoucherRequest.builder()
                        .code("SALE10")
                        .subtotal(BigDecimal.valueOf(400_000))
                        .build()))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ERR_VOUCHER_MIN_ORDER);
  }

  @Test
  void applyVoucher_throwsWhenUsageLimitReached() {
    Voucher voucher = baseVoucher().usageLimit(5).usedCount(5).build();
    when(voucherRepository.findByVoucherCodeIgnoreCase("SALE10")).thenReturn(Optional.of(voucher));

    assertThatThrownBy(
            () ->
                vouchersService.applyVoucher(
                    ApplyVoucherRequest.builder()
                        .code("SALE10")
                        .subtotal(BigDecimal.valueOf(1_000_000))
                        .build()))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ERR_VOUCHER_LIMIT_REACHED);
  }

  @Test
  void applyVoucher_throwsWhenInactive() {
    Voucher voucher = baseVoucher().isActive(false).build();
    when(voucherRepository.findByVoucherCodeIgnoreCase("SALE10")).thenReturn(Optional.of(voucher));

    assertThatThrownBy(
            () ->
                vouchersService.applyVoucher(
                    ApplyVoucherRequest.builder()
                        .code("SALE10")
                        .subtotal(BigDecimal.valueOf(1_000_000))
                        .build()))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ERR_VOUCHER_EXPIRED);
  }

  @Test
  void applyVoucherAndAdapter_rejectExactEndDateBoundary() {
    LocalDateTime exactEnd = LocalDateTime.now().minusNanos(1);
    Voucher expiredAtBoundary = baseVoucher().endDate(exactEnd).build();
    when(voucherRepository.findByVoucherCodeIgnoreCase("SALE10"))
        .thenReturn(Optional.of(expiredAtBoundary));

    assertThatThrownBy(
            () ->
                vouchersService.applyVoucher(
                    ApplyVoucherRequest.builder()
                        .code("SALE10")
                        .subtotal(BigDecimal.valueOf(1_000_000))
                        .build()))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ERR_VOUCHER_EXPIRED);

    LocalDateTime fixedNow = LocalDateTime.of(2026, 12, 2, 12, 0, 0);
    Voucher exactNowVoucher = baseVoucher().endDate(fixedNow).build();
    when(voucherRepository.findByVoucherCodeIgnoreCase("SALE10"))
        .thenReturn(Optional.of(exactNowVoucher));

    assertThatThrownBy(
            () ->
                voucherPersistenceAdapter.applyVoucherAtomic(
                    "SALE10", BigDecimal.valueOf(1_000_000), fixedNow))
        .isInstanceOf(AppException.class)
        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ERR_VOUCHER_EXPIRED);
  }
}
