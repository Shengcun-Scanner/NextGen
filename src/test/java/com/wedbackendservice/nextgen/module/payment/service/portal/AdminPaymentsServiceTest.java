package com.wedbackendservice.nextgen.module.payment.service.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.payment.dto.portal.response.PaymentLedgerSummaryResponse;
import com.wedbackendservice.nextgen.module.payment.mapper.AdminPaymentMapper;
import com.wedbackendservice.nextgen.module.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminPaymentsServiceTest {

  @Mock private PaymentRepository paymentRepository;
  @Mock private SecurityHelper securityHelper;
  @Mock private AdminPaymentMapper adminPaymentMapper;

  @InjectMocks private AdminPaymentsService adminPaymentsService;

  @Test
  void getLedgerSummary_classifiesAllStatusesCorrectlyWithoutInflatingFailedCount() {
    when(paymentRepository.summarizePayments(any(), any()))
        .thenReturn(
            List.<Object[]>of(
                new Object[] {"SUCCESS", "BANK_TRANSFER", 2L, BigDecimal.valueOf(2_000_000)},
                new Object[] {"PAID", "COD", 1L, BigDecimal.valueOf(500_000)},
                new Object[] {"PENDING", "BANK_TRANSFER", 3L, BigDecimal.valueOf(1_500_000)},
                new Object[] {"UNPAID", "COD", 2L, BigDecimal.valueOf(800_000)},
                new Object[] {
                  "CUSTOMER_NOTIFIED", "BANK_TRANSFER", 1L, BigDecimal.valueOf(700_000)
                },
                new Object[] {"REFUND_PENDING", "BANK_TRANSFER", 1L, BigDecimal.valueOf(300_000)},
                new Object[] {"REFUNDED", "BANK_TRANSFER", 2L, BigDecimal.valueOf(600_000)},
                new Object[] {
                  "PARTIALLY_REFUNDED", "BANK_TRANSFER", 1L, BigDecimal.valueOf(200_000)
                },
                new Object[] {"FAILED", "BANK_TRANSFER", 1L, BigDecimal.valueOf(400_000)},
                new Object[] {"EXPIRED", "BANK_TRANSFER", 2L, BigDecimal.valueOf(900_000)},
                new Object[] {"CANCELLED", "BANK_TRANSFER", 4L, BigDecimal.valueOf(1_200_000)}));

    PaymentLedgerSummaryResponse summary =
        adminPaymentsService.getLedgerSummary(
            LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2));

    verify(securityHelper).authenticateStaffOrAdmin();
    assertThat(summary.getTotalTransactions()).isEqualTo(20L);
    assertThat(summary.getSuccessTransactions()).isEqualTo(3L);
    assertThat(summary.getPendingTransactions()).isEqualTo(6L);
    assertThat(summary.getRefundedTransactions()).isEqualTo(3L);
    assertThat(summary.getFailedTransactions()).isEqualTo(3L);

    assertThat(summary.getTotalCollected()).isEqualByComparingTo(BigDecimal.valueOf(2_500_000));
    assertThat(summary.getTotalPending()).isEqualByComparingTo(BigDecimal.valueOf(3_000_000));
    assertThat(summary.getTotalRefundPending()).isEqualByComparingTo(BigDecimal.valueOf(300_000));
    assertThat(summary.getTotalRefunded()).isEqualByComparingTo(BigDecimal.valueOf(800_000));
    assertThat(summary.getCollectedByMethod())
        .containsEntry("BANK_TRANSFER", BigDecimal.valueOf(2_000_000))
        .containsEntry("COD", BigDecimal.valueOf(500_000));
  }
}
