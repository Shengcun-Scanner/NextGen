package com.wedbackendservice.nextgen.module.order.repository;

import com.wedbackendservice.nextgen.module.order.entity.ReturnRequest;
import jakarta.persistence.LockModeType;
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
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ReturnRequestRepository
    extends JpaRepository<ReturnRequest, Long>, JpaSpecificationExecutor<ReturnRequest> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT r FROM ReturnRequest r WHERE r.returnId = :id")
  Optional<ReturnRequest> findByIdForUpdate(@Param("id") Long id);

  @Override
  @EntityGraph(attributePaths = {"order", "order.user", "requestedBy", "inspectedBy"})
  Page<ReturnRequest> findAll(Specification<ReturnRequest> spec, Pageable pageable);

  boolean existsByOrder_OrderIdAndStatusIn(Long orderId, Collection<String> statuses);

  Optional<ReturnRequest> findFirstByOrder_OrderIdOrderByCreatedAtDesc(Long orderId);

  List<ReturnRequest> findByOrder_OrderIdInOrderByCreatedAtDesc(Collection<Long> orderIds);

  @EntityGraph(attributePaths = {"order", "order.user", "requestedBy", "inspectedBy"})
  List<ReturnRequest> findByRequestedBy_UserIdOrOrder_User_UserIdOrderByCreatedAtDesc(
      Long requestedById, Long orderUserId);

  @Query("SELECT COUNT(r) FROM ReturnRequest r WHERE r.status = :status")
  long countByStatus(@Param("status") String status);

  @Query("SELECT COUNT(r) FROM ReturnRequest r WHERE r.status IN :statuses")
  long countByStatusIn(@Param("statuses") Collection<String> statuses);

  @Query("SELECT r.status, COUNT(r) FROM ReturnRequest r GROUP BY r.status")
  List<Object[]> countByStatusGrouped();
}
