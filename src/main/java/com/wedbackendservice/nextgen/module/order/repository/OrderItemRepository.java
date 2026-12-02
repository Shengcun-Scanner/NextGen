package com.wedbackendservice.nextgen.module.order.repository;

import com.wedbackendservice.nextgen.module.order.entity.OrderItem;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
  @Query(
      "SELECT oi FROM OrderItem oi LEFT JOIN FETCH oi.variant v LEFT JOIN FETCH v.product WHERE oi.order.orderId = :orderId")
  List<OrderItem> findByOrderId(@Param("orderId") Long orderId);

  @Query(
      "SELECT oi FROM OrderItem oi LEFT JOIN FETCH oi.variant v LEFT JOIN FETCH v.product WHERE oi.order.orderId IN :orderIds")
  List<OrderItem> findByOrderIdIn(@Param("orderIds") Collection<Long> orderIds);

  @Query(
      "SELECT oi.variant.product.productId, COALESCE(SUM(oi.quantity), 0) "
          + "FROM OrderItem oi "
          + "WHERE oi.order.status <> 'CANCELLED' AND oi.variant.product.productId IN :productIds "
          + "GROUP BY oi.variant.product.productId")
  List<Object[]> countSoldByProductIds(@Param("productIds") Collection<Long> productIds);

  @Query(
      "SELECT DISTINCT oi.variant.variantId FROM OrderItem oi WHERE oi.variant.variantId IN :variantIds")
  List<Long> findVariantIdsHavingItems(@Param("variantIds") Collection<Long> variantIds);

  @Query(
      "SELECT p.productId, COALESCE(SUM(oi.quantity), 0), "
          + "COALESCE(SUM(CASE WHEN oi.totalPrice IS NOT NULL THEN oi.totalPrice ELSE COALESCE(oi.price, 0) * COALESCE(oi.quantity, 1) END), 0), "
          + "COUNT(DISTINCT o.orderId), MAX(oi.price) "
          + "FROM OrderItem oi JOIN oi.order o JOIN oi.variant v JOIN v.product p LEFT JOIN p.category c "
          + "WHERE o.status IN ('CONFIRMED', 'PREPARING', 'PROCESSING', 'PICKED_UP', 'SHIPPING', 'DELIVERED', 'COMPLETED') "
          + "AND (:afterDate IS NULL OR o.createdAt >= :afterDate) "
          + "AND (:filterByCat = false OR c.categoryId IN :categoryIds) "
          + "GROUP BY p.productId")
  List<Object[]> aggregateTopSellingByProduct(
      @Param("afterDate") LocalDateTime afterDate,
      @Param("filterByCat") boolean filterByCat,
      @Param("categoryIds") Collection<Long> categoryIds);

  @Query(
      "SELECT v.variantId, p.productId, COALESCE(SUM(oi.quantity), 0), "
          + "COALESCE(SUM(CASE WHEN oi.totalPrice IS NOT NULL THEN oi.totalPrice ELSE COALESCE(oi.price, 0) * COALESCE(oi.quantity, 1) END), 0), "
          + "COUNT(DISTINCT o.orderId), MAX(oi.price) "
          + "FROM OrderItem oi JOIN oi.order o JOIN oi.variant v JOIN v.product p LEFT JOIN p.category c "
          + "WHERE o.status IN ('CONFIRMED', 'PREPARING', 'PROCESSING', 'PICKED_UP', 'SHIPPING', 'DELIVERED', 'COMPLETED') "
          + "AND (:afterDate IS NULL OR o.createdAt >= :afterDate) "
          + "AND (:filterByCat = false OR c.categoryId IN :categoryIds) "
          + "GROUP BY v.variantId, p.productId")
  List<Object[]> aggregateTopSellingByVariant(
      @Param("afterDate") LocalDateTime afterDate,
      @Param("filterByCat") boolean filterByCat,
      @Param("categoryIds") Collection<Long> categoryIds);

  @Query(
      "SELECT oi.variant.variantId, COALESCE(SUM(oi.quantity), 0) "
          + "FROM OrderItem oi "
          + "WHERE oi.order.status IN ('CONFIRMED', 'PREPARING', 'PROCESSING', 'PICKED_UP', 'SHIPPING', 'DELIVERED', 'COMPLETED') AND oi.variant IS NOT NULL "
          + "GROUP BY oi.variant.variantId")
  List<Object[]> sumSoldUnitsByVariantForValidOrders();

  @Query(
      "SELECT COALESCE(c.categoryId, 0L), COALESCE(c.categoryName, 'Chưa phân loại'), "
          + "COALESCE(SUM(CASE WHEN oi.totalPrice IS NOT NULL THEN oi.totalPrice ELSE COALESCE(oi.price, 0) * COALESCE(oi.quantity, 1) END), 0), "
          + "COALESCE(SUM(oi.quantity), 0) "
          + "FROM OrderItem oi JOIN oi.order o LEFT JOIN oi.variant v LEFT JOIN v.product p LEFT JOIN p.category c "
          + "WHERE o.status = 'COMPLETED' "
          + "GROUP BY c.categoryId, c.categoryName")
  List<Object[]> aggregateCompletedRevenueByCategory();

  @Query(
      "SELECT COALESCE(b.brandId, 0L), COALESCE(b.brandName, 'Khác'), "
          + "COALESCE(SUM(CASE WHEN oi.totalPrice IS NOT NULL THEN oi.totalPrice ELSE COALESCE(oi.price, 0) * COALESCE(oi.quantity, 1) END), 0), "
          + "COALESCE(SUM(oi.quantity), 0) "
          + "FROM OrderItem oi JOIN oi.order o LEFT JOIN oi.variant v LEFT JOIN v.product p LEFT JOIN p.brand b "
          + "WHERE o.status = 'COMPLETED' "
          + "GROUP BY b.brandId, b.brandName")
  List<Object[]> aggregateCompletedRevenueByBrand();

  @Query(
      "SELECT COALESCE(c.categoryId, 0L), COALESCE(c.categoryName, 'Chưa phân loại'), "
          + "COALESCE(SUM(CASE WHEN oi.totalPrice IS NOT NULL THEN oi.totalPrice ELSE COALESCE(oi.price, 0) * COALESCE(oi.quantity, 1) END), 0), "
          + "COALESCE(SUM(oi.quantity), 0) "
          + "FROM OrderItem oi JOIN oi.order o LEFT JOIN oi.variant v LEFT JOIN v.product p LEFT JOIN p.category c "
          + "WHERE o.status = 'COMPLETED' "
          + "AND (o.paymentStatus IS NULL OR UPPER(o.paymentStatus) <> 'REFUNDED') "
          + "AND COALESCE(o.completedAt, o.createdAt) >= :afterDate "
          + "GROUP BY c.categoryId, c.categoryName")
  List<Object[]> aggregateCompletedRevenueByCategoryAfter(
      @Param("afterDate") LocalDateTime afterDate);

  @Query(
      "SELECT COALESCE(b.brandId, 0L), COALESCE(b.brandName, 'Khác'), "
          + "COALESCE(SUM(CASE WHEN oi.totalPrice IS NOT NULL THEN oi.totalPrice ELSE COALESCE(oi.price, 0) * COALESCE(oi.quantity, 1) END), 0), "
          + "COALESCE(SUM(oi.quantity), 0) "
          + "FROM OrderItem oi JOIN oi.order o LEFT JOIN oi.variant v LEFT JOIN v.product p LEFT JOIN p.brand b "
          + "WHERE o.status = 'COMPLETED' "
          + "AND (o.paymentStatus IS NULL OR UPPER(o.paymentStatus) <> 'REFUNDED') "
          + "AND COALESCE(o.completedAt, o.createdAt) >= :afterDate "
          + "GROUP BY b.brandId, b.brandName")
  List<Object[]> aggregateCompletedRevenueByBrandAfter(@Param("afterDate") LocalDateTime afterDate);
}
