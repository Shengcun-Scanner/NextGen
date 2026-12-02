package com.wedbackendservice.nextgen.module.inventory.repository;

import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface InventoryRepository
    extends JpaRepository<Inventory, Long>, JpaSpecificationExecutor<Inventory> {
  Optional<Inventory> findByVariant_VariantId(Long variantId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT i FROM Inventory i WHERE i.variant.variantId = :variantId")
  Optional<Inventory> findWithLockByVariantId(@Param("variantId") Long variantId);

  List<Inventory> findByVariant_VariantIdIn(Collection<Long> variantIds);

  List<Inventory> findByVariant_Product_ProductIdIn(Collection<Long> productIds);

  @Query(
      "SELECT i FROM Inventory i "
          + "JOIN FETCH i.variant v "
          + "JOIN FETCH v.product p "
          + "LEFT JOIN FETCH p.category "
          + "WHERE i.quantity > 0")
  List<Inventory> findWithStockPositive();

  @Modifying(flushAutomatically = true)
  @Query(
      "UPDATE Inventory i SET i.quantity = :qty, i.updatedAt = :now WHERE i.variant.variantId = :variantId")
  int setQuantityAtomic(
      @Param("variantId") Long variantId, @Param("qty") int qty, @Param("now") LocalDateTime now);

  @Modifying(flushAutomatically = true)
  @Query(
      "UPDATE Inventory i SET i.quantity = i.quantity + :qty, i.updatedAt = :now WHERE i.variant.variantId = :variantId")
  int increaseQuantityAtomic(
      @Param("variantId") Long variantId, @Param("qty") int qty, @Param("now") LocalDateTime now);

  @Modifying(flushAutomatically = true)
  @Query(
      "UPDATE Inventory i SET i.reservedQuantity = i.reservedQuantity + :qty, i.updatedAt = :now "
          + "WHERE i.variant.variantId = :variantId AND :qty > 0 AND (i.quantity - i.reservedQuantity) >= :qty")
  int reserveStockAtomic(
      @Param("variantId") Long variantId, @Param("qty") int qty, @Param("now") LocalDateTime now);

  @Modifying(flushAutomatically = true)
  @Query(
      "UPDATE Inventory i SET i.reservedQuantity = CASE WHEN i.reservedQuantity >= :qty THEN i.reservedQuantity - :qty ELSE 0 END, "
          + "i.updatedAt = :now WHERE i.variant.variantId = :variantId")
  int releaseStockAtomic(
      @Param("variantId") Long variantId, @Param("qty") int qty, @Param("now") LocalDateTime now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "UPDATE Inventory i SET i.quantity = i.quantity - :qty, "
          + "i.reservedQuantity = CASE WHEN i.reservedQuantity >= :qty THEN i.reservedQuantity - :qty ELSE 0 END, "
          + "i.updatedAt = :now WHERE i.variant.variantId = :variantId AND i.quantity >= :qty")
  int deductStockAndReservedAtomic(
      @Param("variantId") Long variantId, @Param("qty") int qty, @Param("now") LocalDateTime now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "UPDATE Inventory i SET i.quantity = i.quantity - :qty, "
          + "i.updatedAt = :now WHERE i.variant.variantId = :variantId AND (i.quantity - i.reservedQuantity) >= :qty")
  int deductAvailableStockAtomic(
      @Param("variantId") Long variantId, @Param("qty") int qty, @Param("now") LocalDateTime now);

  @Query(
      "SELECT COALESCE(SUM(i.quantity), 0), COALESCE(SUM(i.reservedQuantity), 0), "
          + "COALESCE(SUM(CASE WHEN (i.quantity - i.reservedQuantity) > 0 THEN (i.quantity - i.reservedQuantity) ELSE 0 END), 0), "
          + "COALESCE(SUM(CASE WHEN (i.quantity - i.reservedQuantity) <= COALESCE(i.minThreshold, 5) THEN 1 ELSE 0 END), 0) "
          + "FROM Inventory i")
  List<Object[]> getInventorySummaryStats();

  @Override
  @EntityGraph(attributePaths = {"variant", "variant.product"})
  Page<Inventory> findAll(Specification<Inventory> spec, Pageable pageable);
}
