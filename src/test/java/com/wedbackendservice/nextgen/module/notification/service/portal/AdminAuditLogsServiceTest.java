package com.wedbackendservice.nextgen.module.notification.service.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.AuditLogListResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.AuditLogResponse;
import com.wedbackendservice.nextgen.module.notification.entity.AuditLog;
import com.wedbackendservice.nextgen.module.notification.mapper.AuditLogMapper;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class AdminAuditLogsServiceTest {

  @Mock private AuditLogRepository auditLogRepository;
  @Mock private SecurityHelper securityHelper;
  @Mock private AuditLogMapper auditLogMapper;

  @InjectMocks private AdminAuditLogsService adminAuditLogsService;

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void getLogs_withSearch_buildsCaseInsensitiveSearchSpecificationAcrossAllFields() {
    AuditLog logEntity =
        AuditLog.builder()
            .logId(1L)
            .action("UPDATE_ORDER")
            .entityName("Orders")
            .entityId(42L)
            .createdAt(LocalDateTime.now())
            .build();
    when(auditLogRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of(logEntity)));
    when(auditLogMapper.toResponse(logEntity))
        .thenReturn(AuditLogResponse.builder().logId(1L).action("UPDATE_ORDER").build());

    AuditLogListResponse response =
        adminAuditLogsService.getLogs(1, 20, null, null, null, null, null, "  Nguyen  ");

    assertThat(response.getItems()).hasSize(1);
    verify(securityHelper).authenticateAdmin();

    ArgumentCaptor<Specification<AuditLog>> specCaptor =
        ArgumentCaptor.forClass(Specification.class);
    verify(auditLogRepository).findAll(specCaptor.capture(), any(Pageable.class));

    Root<AuditLog> root = mock(Root.class);
    CriteriaQuery<?> query = mock(CriteriaQuery.class);
    CriteriaBuilder cb = mock(CriteriaBuilder.class);
    Join<AuditLog, User> userJoin = mock(Join.class);
    Path actionPath = mock(Path.class);
    Path entityNamePath = mock(Path.class);
    Path entityIdPath = mock(Path.class);
    Path fullNamePath = mock(Path.class);
    Path emailPath = mock(Path.class);
    Expression<String> entityIdStrExpr = mock(Expression.class);
    Expression<String> lowerExpr = mock(Expression.class);
    Predicate likePredicate = mock(Predicate.class);
    Predicate orPredicate = mock(Predicate.class);
    Predicate andPredicate = mock(Predicate.class);

    when(root.join("user", JoinType.LEFT)).thenReturn((Join) userJoin);
    when(root.get("action")).thenReturn(actionPath);
    when(root.get("entityName")).thenReturn(entityNamePath);
    when(root.get("entityId")).thenReturn(entityIdPath);
    when(entityIdPath.as(String.class)).thenReturn(entityIdStrExpr);
    when(userJoin.get("fullName")).thenReturn(fullNamePath);
    when(userJoin.get("email")).thenReturn(emailPath);
    when(cb.lower(any(Expression.class))).thenReturn(lowerExpr);
    when(cb.like(any(Expression.class), eq("%nguyen%"))).thenReturn(likePredicate);
    when(cb.or(any(Predicate[].class))).thenReturn(orPredicate);
    when(cb.and(any(Predicate[].class))).thenReturn(andPredicate);

    Predicate result = specCaptor.getValue().toPredicate(root, query, cb);

    assertThat(result).isSameAs(andPredicate);
    verify(query).distinct(true);
    verify(cb, times(4)).like(lowerExpr, "%nguyen%");
    verify(cb, times(4)).lower(any(Expression.class));
    verify(cb).like(entityIdStrExpr, "%nguyen%");
  }

  @Test
  @SuppressWarnings("unchecked")
  void getLogs_withoutSearch_keepsLegacyOverloadCompatibleAndSkipsUserJoin() {
    when(auditLogRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of()));

    AuditLogListResponse response =
        adminAuditLogsService.getLogs(1, 20, null, null, null, null, null);

    assertThat(response.getItems()).isEmpty();
    ArgumentCaptor<Specification<AuditLog>> specCaptor =
        ArgumentCaptor.forClass(Specification.class);
    verify(auditLogRepository).findAll(specCaptor.capture(), any(Pageable.class));

    Root<AuditLog> root = mock(Root.class);
    CriteriaQuery<?> query = mock(CriteriaQuery.class);
    CriteriaBuilder cb = mock(CriteriaBuilder.class);
    Predicate andPredicate = mock(Predicate.class);
    when(cb.and(any(Predicate[].class))).thenReturn(andPredicate);

    specCaptor.getValue().toPredicate(root, query, cb);
    verify(root, never()).join("user", JoinType.LEFT);
    verify(query, never()).distinct(true);
  }
}
