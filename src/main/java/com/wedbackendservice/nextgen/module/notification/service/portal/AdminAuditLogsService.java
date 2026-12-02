package com.wedbackendservice.nextgen.module.notification.service.portal;

import com.wedbackendservice.nextgen.core.dto.PageResponse;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.AuditLogListResponse;
import com.wedbackendservice.nextgen.module.notification.entity.AuditLog;
import com.wedbackendservice.nextgen.module.notification.mapper.AuditLogMapper;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuditLogsService {

  private final com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository
      auditLogRepository;
  private final SecurityHelper securityHelper;
  private final AuditLogMapper auditLogMapper;

  /** API 13.5: nhật ký kiểm toán (chỉ đọc, ADMIN). */
  @Transactional(readOnly = true)
  public AuditLogListResponse getLogs(
      int page,
      int size,
      Long userId,
      String action,
      String entityName,
      LocalDate fromDate,
      LocalDate toDate) {
    return getLogs(page, size, userId, action, entityName, fromDate, toDate, null);
  }

  /** API 13.5: nhật ký kiểm toán (chỉ đọc, ADMIN, hỗ trợ từ khóa tìm kiếm). */
  @Transactional(readOnly = true)
  public AuditLogListResponse getLogs(
      int page,
      int size,
      Long userId,
      String action,
      String entityName,
      LocalDate fromDate,
      LocalDate toDate,
      String search) {
    securityHelper.authenticateAdmin();

    int safePage = Math.max(page, 1);
    int safeSize = Math.min(Math.max(size, 1), 100);
    Pageable pageable =
        PageRequest.of(safePage - 1, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));

    Page<AuditLog> result =
        auditLogRepository.findAll(
            buildSpecification(userId, action, entityName, fromDate, toDate, search), pageable);

    return AuditLogListResponse.builder()
        .items(result.getContent().stream().map(auditLogMapper::toResponse).toList())
        .pageInfo(PageResponse.of(safePage, safeSize, result))
        .build();
  }

  private Specification<AuditLog> buildSpecification(
      Long userId,
      String action,
      String entityName,
      LocalDate fromDate,
      LocalDate toDate,
      String search) {
    return (root, query, cb) -> {
      List<Predicate> predicates = new ArrayList<>();
      boolean hasSearch = search != null && !search.isBlank();
      Join<AuditLog, com.wedbackendservice.nextgen.module.user.entity.User> userJoin = null;
      if (userId != null || hasSearch) {
        userJoin = root.join("user", JoinType.LEFT);
      }
      if (userId != null) {
        predicates.add(cb.equal(userJoin.get("userId"), userId));
      }
      if (action != null && !action.isBlank()) {
        predicates.add(
            cb.like(cb.lower(root.get("action")), "%" + action.trim().toLowerCase() + "%"));
      }
      if (entityName != null && !entityName.isBlank()) {
        predicates.add(cb.equal(cb.lower(root.get("entityName")), entityName.trim().toLowerCase()));
      }
      if (fromDate != null) {
        predicates.add(
            cb.greaterThanOrEqualTo(root.<LocalDateTime>get("createdAt"), fromDate.atStartOfDay()));
      }
      if (toDate != null) {
        predicates.add(
            cb.lessThanOrEqualTo(
                root.<LocalDateTime>get("createdAt"), toDate.atTime(LocalTime.MAX)));
      }
      if (hasSearch) {
        if (query != null) {
          query.distinct(true);
        }
        String like = "%" + search.trim().toLowerCase() + "%";
        predicates.add(
            cb.or(
                cb.like(cb.lower(root.get("action")), like),
                cb.like(cb.lower(root.get("entityName")), like),
                cb.like(root.get("entityId").as(String.class), like),
                cb.like(cb.lower(userJoin.get("fullName")), like),
                cb.like(cb.lower(userJoin.get("email")), like)));
      }
      return cb.and(predicates.toArray(new Predicate[0]));
    };
  }
}
