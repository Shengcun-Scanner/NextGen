package com.wedbackendservice.nextgen.module.order.repository;

import com.wedbackendservice.nextgen.module.order.entity.Order;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderRepository
    extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {

  @Query(
      "SELECT o FROM Order o WHERE o.status = 'PENDING_PAYMENT' AND (o.paymentStatus IS NULL OR (UPPER(o.paymentStatus) NOT IN ('PAID', 'SUCCESS', 'CUSTOMER_NOTIFIED'))) AND o.createdAt <= :expiredBefore")
  List<Order> findExpiredPendingOrders(
      @Param("expiredBefore") java.time.LocalDateTime expiredBefore);

  @Query("SELECT o FROM Order o WHERE o.status NOT IN ('CANCELLED', 'RETURNING')")
  List<Order> findValidOrdersForReports();

  @Query("SELECT o FROM Order o WHERE o.status = 'COMPLETED'")
  List<Order> findCompletedOrdersForReports();

  @Query(
      "SELECT o FROM Order o WHERE o.status NOT IN ('CANCELLED', 'RETURNING') AND o.createdAt >= :afterDate")
  List<Order> findValidOrdersForReportsAfter(@Param("afterDate") java.time.LocalDateTime afterDate);

  @Query(
      "SELECT COUNT(o), COALESCE(SUM(CASE WHEN o.finalAmount IS NOT NULL THEN o.finalAmount ELSE COALESCE(o.totalAmount, 0) END), 0) "
          + "FROM Order o WHERE o.status = 'COMPLETED'")
  List<Object[]> getCompletedOrderTotals();

  @Query(
      "SELECT COALESCE(o.completedAt, o.createdAt), CASE WHEN o.finalAmount IS NOT NULL THEN o.finalAmount ELSE COALESCE(o.totalAmount, 0) END "
          + "FROM Order o WHERE o.status = 'COMPLETED' "
          + "AND (o.paymentStatus IS NULL OR UPPER(o.paymentStatus) <> 'REFUNDED') "
          + "AND (:afterDate IS NULL OR COALESCE(o.completedAt, o.createdAt) >= :afterDate) "
          + "ORDER BY COALESCE(o.completedAt, o.createdAt) ASC")
  List<Object[]> findCompletedOrderDateAndAmountAfter(
      @Param("afterDate") java.time.LocalDateTime afterDate);

  Optional<Order> findByOrderCode(String orderCode);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT o FROM Order o WHERE o.orderId = :orderId")
  Optional<Order> findByIdForUpdate(@Param("orderId") Long orderId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT o FROM Order o WHERE o.orderCode = :orderCode")
  Optional<Order> findByOrderCodeForUpdate(@Param("orderCode") String orderCode);

  boolean existsByOrderCode(String orderCode);

  @Query("SELECT o FROM Order o WHERE o.user.userId = :userId ORDER BY o.createdAt DESC")
  List<Order> findByUserIdOrderByCreatedAtDesc(@Param("userId") Long userId);

  Page<Order> findByUser_UserId(Long userId, Pageable pageable);

  @Query("SELECT o FROM Order o WHERE o.user.userId = :userId ORDER BY o.createdAt DESC")
  List<Order> findByUserIdOrderByCreatedAtDesc(@Param("userId") Long userId, Pageable pageable);

  @Query(
      """
        SELECT o.user.userId, COUNT(o), COALESCE(SUM(o.finalAmount), 0)
        FROM Order o
        WHERE o.user.userId IN :ids
        GROUP BY o.user.userId
        """)
  List<Object[]> statsByUserIds(@Param("ids") Collection<Long> ids);

  long countByUser_UserId(Long userId);

  long countByStatus(String status);

  @Query("SELECT o.status, COUNT(o) FROM Order o GROUP BY o.status")
  List<Object[]> countGroupByStatus();

  @Query("SELECT COUNT(o) FROM Order o WHERE o.user.userId = :userId AND o.status = :status")
  long countByUser_UserIdAndStatus(@Param("userId") Long userId, @Param("status") String status);

  @Query("SELECT COALESCE(SUM(o.finalAmount), 0) FROM Order o WHERE o.user.userId = :userId")
  java.math.BigDecimal sumTotalSpentByUserId(@Param("userId") Long userId);

  @Query(
      "SELECT COALESCE(SUM(o.finalAmount), 0) FROM Order o WHERE o.user.userId = :userId AND o.status = 'COMPLETED'")
  java.math.BigDecimal sumLifetimeValueByUserId(@Param("userId") Long userId);

  @Query(
      "SELECT COUNT(o), "
          + "COALESCE(SUM(CASE WHEN o.status = 'COMPLETED' THEN 1 ELSE 0 END), 0), "
          + "COALESCE(SUM(CASE WHEN o.status = 'CANCELLED' THEN 1 ELSE 0 END), 0), "
          + "COALESCE(SUM(CASE WHEN o.status = 'COMPLETED' THEN o.finalAmount ELSE 0 END), 0) "
          + "FROM Order o WHERE o.user.userId = :userId")
  List<Object[]> getUserShoppingSummary(@Param("userId") Long userId);
}
