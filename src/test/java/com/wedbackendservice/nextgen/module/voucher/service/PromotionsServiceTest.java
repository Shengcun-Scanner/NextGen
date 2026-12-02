package com.wedbackendservice.nextgen.module.voucher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import com.wedbackendservice.nextgen.module.voucher.dto.client.response.ActivePromotionResponse;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.request.CreatePromotionRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.request.PromotionVariantItemRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.request.UpdatePromotionStatusRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.response.CreatePromotionResponse;
import com.wedbackendservice.nextgen.module.voucher.entity.Promotion;
import com.wedbackendservice.nextgen.module.voucher.entity.PromotionVariant;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PromotionsServiceTest {

  @Mock private PromotionRepository promotionRepository;
  @Mock private PromotionVariantRepository promotionVariantRepository;
  @Mock private ProductVariantRepository productVariantRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private AuditLogRepository auditLogRepository;
  @Mock private SecurityHelper securityHelper;

  @InjectMocks private PromotionsService promotionsService;

  private User adminUser;
  private Product product;
  private ProductVariant variant;

  @BeforeEach
  void setUp() {
    adminUser = User.builder().userId(1L).fullName("Admin").role(Role.ADMIN).build();
    product = Product.builder().productId(10L).productName("iPhone 16 Pro").build();
    variant =
        ProductVariant.builder()
            .variantId(100L)
            .product(product)
            .sku("IP16P-256")
            .price(BigDecimal.valueOf(30000000))
            .build();
  }

  @Test
  void createPromotion_throwsWhenProductAlreadyInOverlappingCampaign() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(adminUser);
    when(productVariantRepository.findAllById(List.of(100L))).thenReturn(List.of(variant));

    Promotion existingPromo =
        Promotion.builder()
            .promotionId(5L)
            .promotionName("Flash Sale Thang 11")
            .status("ACTIVE")
            .endDate(LocalDateTime.now().plusDays(5))
            .build();
    PromotionVariant conflict =
        PromotionVariant.builder().promotion(existingPromo).variant(variant).build();

    when(promotionVariantRepository.findConflictingPromotionVariants(
            any(), any(), isNull(), any(), any(), any()))
        .thenReturn(List.of(conflict));

    CreatePromotionRequest req =
        CreatePromotionRequest.builder()
            .name("Black Friday")
            .startAt(LocalDateTime.now().plusHours(1).toString())
            .endAt(LocalDateTime.now().plusDays(3).toString())
            .status("ACTIVE")
            .variants(
                List.of(
                    PromotionVariantItemRequest.builder()
                        .variantId(100L)
                        .promoPrice(BigDecimal.valueOf(25000000))
                        .build()))
            .build();

    assertThatThrownBy(() -> promotionsService.createPromotion(req))
        .isInstanceOf(AppException.class)
        .hasMessageContaining("Flash Sale Thang 11");

    verify(promotionRepository, never()).save(any());
  }

  @Test
  void createPromotion_succeedsWhenNoOverlappingCampaign() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(adminUser);
    when(productVariantRepository.findAllById(List.of(100L))).thenReturn(List.of(variant));
    when(promotionVariantRepository.findConflictingPromotionVariants(
            any(), any(), isNull(), any(), any(), any()))
        .thenReturn(List.of());
    when(promotionRepository.save(any(Promotion.class)))
        .thenAnswer(
            inv -> {
              Promotion p = inv.getArgument(0);
              p.setPromotionId(9L);
              return p;
            });

    CreatePromotionRequest req =
        CreatePromotionRequest.builder()
            .name("Sale Sau Khi Het Han")
            .startAt(LocalDateTime.now().plusDays(10).toString())
            .endAt(LocalDateTime.now().plusDays(12).toString())
            .status("UPCOMING")
            .variants(
                List.of(
                    PromotionVariantItemRequest.builder()
                        .variantId(100L)
                        .promoPrice(BigDecimal.valueOf(25000000))
                        .build()))
            .build();

    CreatePromotionResponse res = promotionsService.createPromotion(req);
    assertThat(res.getPromotionId()).isEqualTo(9L);
    assertThat(res.getAppliedVariantsCount()).isEqualTo(1);
  }

  @Test
  void createPromotion_requiresPromoPriceStrictlyLowerThanCurrentSellingPrice() {
    ProductVariant discountedVariant =
        ProductVariant.builder()
            .variantId(101L)
            .product(product)
            .sku("IP16P-256-SALE")
            .compareAtPrice(BigDecimal.valueOf(30_000_000))
            .price(BigDecimal.valueOf(26_000_000))
            .build();

    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(adminUser);
    when(productVariantRepository.findAllById(List.of(101L))).thenReturn(List.of(discountedVariant));
    when(promotionVariantRepository.findConflictingPromotionVariants(
            any(), any(), isNull(), any(), any(), any()))
        .thenReturn(List.of());
    when(promotionRepository.save(any(Promotion.class)))
        .thenAnswer(
            inv -> {
              Promotion p = inv.getArgument(0);
              p.setPromotionId(11L);
              return p;
            });

    CreatePromotionRequest validReq =
        CreatePromotionRequest.builder()
            .name("Flash Sale Valid")
            .startAt(LocalDateTime.now().plusDays(1).toString())
            .endAt(LocalDateTime.now().plusDays(2).toString())
            .status("UPCOMING")
            .variants(
                List.of(
                    PromotionVariantItemRequest.builder()
                        .variantId(101L)
                        .promoPrice(BigDecimal.valueOf(25_000_000))
                        .build()))
            .build();

    CreatePromotionResponse res = promotionsService.createPromotion(validReq);
    assertThat(res.getPromotionId()).isEqualTo(11L);

    for (BigDecimal badPrice :
        List.of(
            BigDecimal.valueOf(27_000_000),
            BigDecimal.valueOf(26_000_000),
            BigDecimal.ZERO)) {
      CreatePromotionRequest invalidReq =
          CreatePromotionRequest.builder()
              .name("Flash Sale Invalid")
              .startAt(LocalDateTime.now().plusDays(1).toString())
              .endAt(LocalDateTime.now().plusDays(2).toString())
              .status("UPCOMING")
              .variants(
                  List.of(
                      PromotionVariantItemRequest.builder()
                          .variantId(101L)
                          .promoPrice(badPrice)
                          .build()))
              .build();

      assertThatThrownBy(() -> promotionsService.createPromotion(invalidReq))
          .isInstanceOf(AppException.class)
          .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ERR_PROMO_PRICE_INVALID);
    }
  }

  @Test
  void getActivePromotions_usesCompareAtPriceForListPriceAndDiscountPercent() {
    ProductVariant discountedVariant =
        ProductVariant.builder()
            .variantId(101L)
            .product(product)
            .sku("IP16P-256-SALE")
            .compareAtPrice(BigDecimal.valueOf(30_000_000))
            .price(BigDecimal.valueOf(26_000_000))
            .build();
    Promotion activePromo =
        Promotion.builder()
            .promotionId(12L)
            .promotionName("Flash Sale Active")
            .startDate(LocalDateTime.now().minusHours(1))
            .endDate(LocalDateTime.now().plusHours(2))
            .status("ACTIVE")
            .build();
    PromotionVariant pv =
        PromotionVariant.builder()
            .promoVariantId(501L)
            .promotion(activePromo)
            .variant(discountedVariant)
            .promotionalPrice(BigDecimal.valueOf(24_000_000))
            .build();

    when(promotionRepository.findActivePromotions(any(LocalDateTime.class)))
        .thenReturn(List.of(activePromo));
    when(promotionVariantRepository.findByPromotionIdInWithVariantAndProduct(List.of(12L)))
        .thenReturn(List.of(pv));
    when(inventoryRepository.findByVariant_VariantIdIn(List.of(101L))).thenReturn(List.of());

    List<ActivePromotionResponse> active = promotionsService.getActivePromotions();

    assertThat(active).hasSize(1);
    assertThat(active.get(0).getVariants()).hasSize(1);
    assertThat(active.get(0).getVariants().get(0).getListPrice())
        .isEqualByComparingTo(BigDecimal.valueOf(30_000_000));
    assertThat(active.get(0).getVariants().get(0).getDiscountPercent()).isEqualTo(20);
  }

  @Test
  void promotionResolveStatus_evaluatesScheduleDynamicallyWhilePreservingManualPauseAndEnded() {
    LocalDateTime now = LocalDateTime.of(2026, 12, 2, 12, 0);

    Promotion staleActivePastEnd =
        Promotion.builder()
            .status("ACTIVE")
            .isActive(true)
            .startDate(now.minusDays(5))
            .endDate(now.minusMinutes(1))
            .build();
    assertThat(staleActivePastEnd.resolveStatus(now)).isEqualTo("ENDED");

    Promotion staleUpcomingNowActive =
        Promotion.builder()
            .status("UPCOMING")
            .isActive(true)
            .startDate(now.minusHours(1))
            .endDate(now.plusDays(2))
            .build();
    assertThat(staleUpcomingNowActive.resolveStatus(now)).isEqualTo("ACTIVE");

    Promotion staleActiveNotStarted =
        Promotion.builder()
            .status("ACTIVE")
            .isActive(true)
            .startDate(now.plusHours(2))
            .endDate(now.plusDays(3))
            .build();
    assertThat(staleActiveNotStarted.resolveStatus(now)).isEqualTo("UPCOMING");

    Promotion manuallyPaused =
        Promotion.builder()
            .status("PAUSED")
            .isActive(false)
            .startDate(now.minusDays(1))
            .endDate(now.plusDays(1))
            .build();
    assertThat(manuallyPaused.resolveStatus(now)).isEqualTo("PAUSED");

    Promotion inactiveWithoutEndedStatus =
        Promotion.builder()
            .status("ACTIVE")
            .isActive(false)
            .startDate(now.minusDays(1))
            .endDate(now.plusDays(1))
            .build();
    assertThat(inactiveWithoutEndedStatus.resolveStatus(now)).isEqualTo("PAUSED");

    Promotion manuallyEnded =
        Promotion.builder()
            .status("ENDED")
            .isActive(false)
            .startDate(now.minusDays(1))
            .endDate(now.plusDays(5))
            .build();
    assertThat(manuallyEnded.resolveStatus(now)).isEqualTo("ENDED");
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void getAdminPromotions_resolvesDynamicStatusAndBuildsEffectiveStatusSpecification() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(adminUser);
    Promotion expiredButMarkedActive =
        Promotion.builder()
            .promotionId(21L)
            .promotionName("Expired Flash Sale")
            .status("ACTIVE")
            .isActive(true)
            .startDate(LocalDateTime.now().minusDays(3))
            .endDate(LocalDateTime.now().minusHours(1))
            .build();

    when(promotionRepository.findAll(
            any(org.springframework.data.jpa.domain.Specification.class),
            any(org.springframework.data.domain.Pageable.class)))
        .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(expiredButMarkedActive)));
    when(promotionVariantRepository.findByPromotionIdInWithVariantAndProduct(List.of(21L)))
        .thenReturn(List.of());

    var res = promotionsService.getAdminPromotions(1, 10, "ENDED");

    assertThat(res.getContent()).hasSize(1);
    assertThat(res.getContent().get(0).getStatus()).isEqualTo("ENDED");

    var specCaptor =
        org.mockito.ArgumentCaptor.forClass(org.springframework.data.jpa.domain.Specification.class);
    verify(promotionRepository)
        .findAll(specCaptor.capture(), any(org.springframework.data.domain.Pageable.class));

    jakarta.persistence.criteria.Root<Promotion> root = mock(jakarta.persistence.criteria.Root.class);
    jakarta.persistence.criteria.CriteriaQuery<?> query =
        mock(jakarta.persistence.criteria.CriteriaQuery.class);
    jakarta.persistence.criteria.CriteriaBuilder cb =
        mock(jakarta.persistence.criteria.CriteriaBuilder.class);
    jakarta.persistence.criteria.Path statusPath = mock(jakarta.persistence.criteria.Path.class);
    jakarta.persistence.criteria.Path isActivePath = mock(jakarta.persistence.criteria.Path.class);
    jakarta.persistence.criteria.Path endDatePath = mock(jakarta.persistence.criteria.Path.class);
    jakarta.persistence.criteria.Expression coalesceExpr =
        mock(jakarta.persistence.criteria.Expression.class);
    jakarta.persistence.criteria.Expression upperExpr =
        mock(jakarta.persistence.criteria.Expression.class);
    jakarta.persistence.criteria.Predicate pred = mock(jakarta.persistence.criteria.Predicate.class);

    when(root.get("status")).thenReturn(statusPath);
    when(root.get("isActive")).thenReturn(isActivePath);
    when(root.get("endDate")).thenReturn(endDatePath);
    when(cb.coalesce(statusPath, "")).thenReturn(coalesceExpr);
    when(cb.upper(coalesceExpr)).thenReturn(upperExpr);
    when(cb.notEqual(any(), any(String.class))).thenReturn(pred);
    when(cb.equal(any(), any(String.class))).thenReturn(pred);
    when(cb.isNull(any())).thenReturn(pred);
    when(cb.isTrue(any())).thenReturn(pred);
    when(cb.isNotNull(any())).thenReturn(pred);
    when(cb.lessThan(any(), any(LocalDateTime.class))).thenReturn(pred);
    lenient().when(cb.or(any(jakarta.persistence.criteria.Predicate[].class))).thenReturn(pred);
    lenient()
        .when(
            cb.or(
                any(jakarta.persistence.criteria.Predicate.class),
                any(jakarta.persistence.criteria.Predicate.class)))
        .thenReturn(pred);
    lenient()
        .when(
            cb.or(
                any(jakarta.persistence.criteria.Predicate.class),
                any(jakarta.persistence.criteria.Predicate.class),
                any(jakarta.persistence.criteria.Predicate.class)))
        .thenReturn(pred);
    lenient().when(cb.and(any(jakarta.persistence.criteria.Predicate[].class))).thenReturn(pred);
    lenient()
        .when(
            cb.and(
                any(jakarta.persistence.criteria.Predicate.class),
                any(jakarta.persistence.criteria.Predicate.class)))
        .thenReturn(pred);
    lenient()
        .when(
            cb.and(
                any(jakarta.persistence.criteria.Predicate.class),
                any(jakarta.persistence.criteria.Predicate.class),
                any(jakarta.persistence.criteria.Predicate.class)))
        .thenReturn(pred);

    specCaptor.getValue().toPredicate(root, query, cb);
    verify(cb).lessThan(eq(endDatePath), any(LocalDateTime.class));
  }

  @Test
  void updatePromotionStatus_restoresPausedToUpcomingAndSyncsStartDateWhenActivatingUpcoming() {
    when(securityHelper.authenticateStaffOrAdmin()).thenReturn(adminUser);

    Promotion pausedUpcoming =
        Promotion.builder()
            .promotionId(30L)
            .promotionName("Future Flash Sale")
            .status("PAUSED")
            .isActive(false)
            .startDate(LocalDateTime.now().plusDays(1))
            .endDate(LocalDateTime.now().plusDays(3))
            .build();
    PromotionVariant pv = PromotionVariant.builder().promotion(pausedUpcoming).variant(variant).build();

    when(promotionRepository.findById(30L)).thenReturn(java.util.Optional.of(pausedUpcoming));
    when(promotionVariantRepository.findByPromotion_PromotionId(30L)).thenReturn(List.of(pv));
    when(promotionVariantRepository.findConflictingPromotionVariants(
            any(), any(), eq(30L), any(), any(), any()))
        .thenReturn(List.of());

    var restored =
        promotionsService.updatePromotionStatus(
            30L, UpdatePromotionStatusRequest.builder().status("UPCOMING").build());
    assertThat(restored.getStatus()).isEqualTo("UPCOMING");
    assertThat(pausedUpcoming.getIsActive()).isTrue();

    var activated =
        promotionsService.updatePromotionStatus(
            30L, UpdatePromotionStatusRequest.builder().status("ACTIVE").build());
    assertThat(activated.getStatus()).isEqualTo("ACTIVE");
    assertThat(pausedUpcoming.getIsActive()).isTrue();
    assertThat(pausedUpcoming.getStartDate()).isBeforeOrEqualTo(LocalDateTime.now());
  }
}
