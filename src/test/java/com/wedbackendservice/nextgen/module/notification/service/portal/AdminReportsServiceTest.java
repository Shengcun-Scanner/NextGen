package com.wedbackendservice.nextgen.module.notification.service.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.ProductRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminReportsServiceTest {

  @Mock private SecurityHelper securityHelper;
  @Mock private OrderRepository orderRepository;
  @Mock private OrderItemRepository orderItemRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private ProductVariantRepository productVariantRepository;
  @Mock private ProductRepository productRepository;

  @InjectMocks private AdminReportsService adminReportsService;

  @Test
  void getTopSelling_productScope_sumsInventoryOncePerVariant_andAvoidsFullTableLoads() {
    when(orderItemRepository.aggregateTopSellingByProduct(any(), anyBoolean(), anyList()))
        .thenReturn(
            List.<Object[]>of(
                new Object[] {10L, 50L, BigDecimal.valueOf(500_000_000L), 50, BigDecimal.valueOf(10_000_000L)}));

    Product phone = Product.builder().productId(10L).productName("iPhone 16 Pro").build();
    ProductVariant v1 = ProductVariant.builder().variantId(101L).product(phone).build();
    ProductVariant v2 = ProductVariant.builder().variantId(102L).product(phone).build();
    when(productRepository.findAllById(any())).thenReturn(List.of(phone));
    when(inventoryRepository.findByVariant_Product_ProductIdIn(any()))
        .thenReturn(
            List.of(
                Inventory.builder().inventoryId(1L).variant(v1).quantity(10).reservedQuantity(2).build(),
                Inventory.builder().inventoryId(2L).variant(v2).quantity(5).reservedQuantity(1).build()));

    var res = adminReportsService.getTopSelling("REVENUE", "PRODUCT", 10, "ALL", null);

    assertThat(res).hasSize(1);
    assertThat(res.get(0).getUnitsSold()).isEqualTo(50L);
    assertThat(res.get(0).getOnHandQty()).isEqualTo(15);
    assertThat(res.get(0).getAvailableQty()).isEqualTo(12);

    verify(inventoryRepository, never()).findAll();
    verify(orderRepository, never()).findValidOrdersForReports();
  }

  @Test
  void getRevenueAnalytics_usesAggregatedSqlWithoutLoadingOrderEntities() {
    when(orderRepository.getCompletedOrderTotals())
        .thenReturn(List.<Object[]>of(new Object[] {14L, BigDecimal.valueOf(350_000_000L)}));
    when(orderRepository.findCompletedOrderDateAndAmountAfter(any(LocalDateTime.class)))
        .thenReturn(
            List.<Object[]>of(
                new Object[] {LocalDateTime.now(), BigDecimal.valueOf(10_000_000L)},
                new Object[] {LocalDateTime.now(), BigDecimal.valueOf(20_000_000L)}));
    when(orderItemRepository.aggregateCompletedRevenueByCategoryAfter(any(LocalDateTime.class)))
        .thenReturn(
            List.<Object[]>of(new Object[] {1L, "Điện thoại", BigDecimal.valueOf(30_000_000L), 2L}));
    when(orderItemRepository.aggregateCompletedRevenueByBrandAfter(any(LocalDateTime.class)))
        .thenReturn(
            List.<Object[]>of(new Object[] {1L, "Apple", BigDecimal.valueOf(30_000_000L), 2L}));

    var analytics = adminReportsService.getRevenueAnalytics("DAY");

    assertThat(analytics.getAllTimeTotalOrders()).isEqualTo(14L);
    assertThat(analytics.getAllTimeTotalRevenue())
        .isEqualByComparingTo(BigDecimal.valueOf(350_000_000L));
    assertThat(analytics.getTotalOrders()).isEqualTo(2L);
    assertThat(analytics.getTotalRevenue()).isEqualByComparingTo(BigDecimal.valueOf(30_000_000L));
    assertThat(analytics.getByCategory()).hasSize(1);
    assertThat(analytics.getByBrand()).hasSize(1);
    verify(orderRepository, never()).findCompletedOrdersForReports();
    verify(orderRepository).getCompletedOrderTotals();
  }

  @Test
  void getRevenueAnalytics_dayPeriod_excludesOutOfWindowOrdersFromTotalsAndTimeline_whileKeepingMomGrowth() {
    LocalDateTime now = LocalDateTime.now();
    LocalDateTime prevMonthOrderDate =
        now.minusMonths(1).toLocalDate().withDayOfMonth(15).atTime(12, 0);

    when(orderRepository.getCompletedOrderTotals())
        .thenReturn(List.<Object[]>of(new Object[] {3L, BigDecimal.valueOf(45_000_000L)}));
    when(orderRepository.findCompletedOrderDateAndAmountAfter(any(LocalDateTime.class)))
        .thenReturn(
            List.<Object[]>of(
                new Object[] {prevMonthOrderDate, BigDecimal.valueOf(15_000_000L)},
                new Object[] {now, BigDecimal.valueOf(10_000_000L)},
                new Object[] {now, BigDecimal.valueOf(20_000_000L)}));
    when(orderItemRepository.aggregateCompletedRevenueByCategoryAfter(any(LocalDateTime.class)))
        .thenReturn(
            List.<Object[]>of(new Object[] {1L, "Điện thoại", BigDecimal.valueOf(30_000_000L), 2L}));
    when(orderItemRepository.aggregateCompletedRevenueByBrandAfter(any(LocalDateTime.class)))
        .thenReturn(
            List.<Object[]>of(new Object[] {1L, "Apple", BigDecimal.valueOf(30_000_000L), 2L}));

    var analytics = adminReportsService.getRevenueAnalytics("DAY");

    assertThat(analytics.getAllTimeTotalOrders()).isEqualTo(3L);
    assertThat(analytics.getAllTimeTotalRevenue())
        .isEqualByComparingTo(BigDecimal.valueOf(45_000_000L));
    assertThat(analytics.getTotalOrders()).isEqualTo(2L);
    assertThat(analytics.getTotalRevenue()).isEqualByComparingTo(BigDecimal.valueOf(30_000_000L));
    assertThat(analytics.getAverageOrderValue())
        .isEqualByComparingTo(BigDecimal.valueOf(15_000_000L));
    assertThat(analytics.getTimeline()).hasSize(7);
    assertThat(analytics.getMonthOverMonthGrowthPercent()).isEqualTo(100.0);

    var earliestCaptor = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
    verify(orderRepository).findCompletedOrderDateAndAmountAfter(earliestCaptor.capture());
    assertThat(earliestCaptor.getValue())
        .isEqualTo(now.minusMonths(1).toLocalDate().withDayOfMonth(1).atStartOfDay());

    var cutoffCaptor = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
    verify(orderItemRepository).aggregateCompletedRevenueByCategoryAfter(cutoffCaptor.capture());
    assertThat(cutoffCaptor.getValue()).isEqualTo(now.minusDays(6).toLocalDate().atStartOfDay());
    verify(orderItemRepository).aggregateCompletedRevenueByBrandAfter(cutoffCaptor.getValue());
  }

  @Test
  void getRevenueAnalytics_emptyCurrentPeriod_stillReturnsAllTimeCompletedTotals() {
    when(orderRepository.getCompletedOrderTotals())
        .thenReturn(List.<Object[]>of(new Object[] {14L, BigDecimal.valueOf(350_000_000L)}));
    when(orderRepository.findCompletedOrderDateAndAmountAfter(any(LocalDateTime.class)))
        .thenReturn(List.of());

    var analytics = adminReportsService.getRevenueAnalytics("DAY");

    assertThat(analytics.getAllTimeTotalOrders()).isEqualTo(14L);
    assertThat(analytics.getAllTimeTotalRevenue())
        .isEqualByComparingTo(BigDecimal.valueOf(350_000_000L));
    assertThat(analytics.getTotalOrders()).isEqualTo(0L);
    assertThat(analytics.getTotalRevenue()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(analytics.getTimeline()).hasSize(7);
  }
}
