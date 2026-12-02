package com.wedbackendservice.nextgen.module.notification.service.client;

import com.wedbackendservice.nextgen.core.dto.PageResponse;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.realtime.PortalEventPublisher;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.notification.dto.client.request.SupportTicketCreateRequest;
import com.wedbackendservice.nextgen.module.notification.dto.client.response.SupportTicketResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.request.SupportTicketResolveRequest;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.AdminSupportTicketListResponse;
import com.wedbackendservice.nextgen.module.notification.entity.Notification;
import com.wedbackendservice.nextgen.module.notification.entity.SupportTicket;
import com.wedbackendservice.nextgen.module.notification.enums.TicketPriority;
import com.wedbackendservice.nextgen.module.notification.enums.TicketStatus;
import com.wedbackendservice.nextgen.module.notification.mapper.SupportTicketMapper;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.repository.NotificationRepository;
import com.wedbackendservice.nextgen.module.notification.repository.SupportTicketRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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
public class SupportTicketsService {

  private final SupportTicketRepository supportTicketRepository;
  private final SecurityHelper securityHelper;
  private final SupportTicketMapper supportTicketMapper;

  @Autowired(required = false)
  private PortalEventPublisher portalEventPublisher;

  @Autowired(required = false)
  private NotificationRepository notificationRepository;

  @Autowired(required = false)
  private AuditLogRepository auditLogRepository;

  /** API 12.4: gửi phiếu hỗ trợ. */
  @Transactional
  public SupportTicketResponse createTicket(SupportTicketCreateRequest request) {
    User user = securityHelper.getCurrentUser();

    SupportTicket ticket =
        SupportTicket.builder()
            .user(user)
            .subject(request.getSubject().trim())
            .description(request.getDescription().trim())
            .priority(normalizePriority(request.getPriority()))
            .status(TicketStatus.OPEN.name())
            .build();
    SupportTicket savedTicket = supportTicketRepository.save(ticket);
    if (portalEventPublisher != null) {
      portalEventPublisher.publish(
          "REVIEWS",
          "TICKET_CREATED",
          String.valueOf(savedTicket.getTicketId()),
          "Có yêu cầu hỗ trợ mới: " + savedTicket.getSubject());
    }
    return supportTicketMapper.toResponse(savedTicket);
  }

  /** Lấy danh sách phiếu hỗ trợ của khách hàng hiện tại hoặc theo targetUserId. */
  @Transactional(readOnly = true)
  public List<SupportTicketResponse> getMyTickets(Long targetUserId) {
    User currentUser = securityHelper.getCurrentUser();
    List<SupportTicket> tickets;
    if (targetUserId != null
        && (currentUser.getRole() == com.wedbackendservice.nextgen.module.user.enums.Role.ADMIN
            || currentUser.getRole()
                == com.wedbackendservice.nextgen.module.user.enums.Role.STAFF)) {
      tickets = supportTicketRepository.findByUser_UserIdOrderByCreatedAtDesc(targetUserId);
    } else {
      tickets = supportTicketRepository.findByUserOrderByCreatedAtDesc(currentUser);
    }
    return tickets.stream().map(supportTicketMapper::toResponse).toList();
  }

  /** API 12.5: quản lý phiếu hỗ trợ (STAFF / ADMIN). */
  @Transactional(readOnly = true)
  public AdminSupportTicketListResponse getAdminTickets(
      int page, int size, String status, String priority, String search) {
    securityHelper.authenticateStaffOrAdmin();

    int safePage = Math.max(page, 1);
    int safeSize = Math.min(Math.max(size, 1), 100);
    Pageable pageable =
        PageRequest.of(safePage - 1, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));

    Page<SupportTicket> result =
        supportTicketRepository.findAll(buildSpecification(status, priority, search), pageable);

    Map<String, Long> statusCounts = new LinkedHashMap<>();
    for (TicketStatus ticketStatus : TicketStatus.values()) {
      statusCounts.put(ticketStatus.name(), 0L);
    }
    for (Object[] row : supportTicketRepository.countByStatusGrouped()) {
      if (row[0] != null && row[1] != null) {
        statusCounts.put((String) row[0], ((Number) row[1]).longValue());
      }
    }

    return AdminSupportTicketListResponse.builder()
        .items(result.getContent().stream().map(supportTicketMapper::toResponse).toList())
        .pageInfo(PageResponse.of(safePage, safeSize, result))
        .statusCounts(statusCounts)
        .build();
  }

  /** API 12.5 phụ: cập nhật và phản hồi phiếu hỗ trợ. */
  @Transactional
  public SupportTicketResponse updateTicket(Long ticketId, SupportTicketResolveRequest request) {
    User staff = securityHelper.authenticateStaffOrAdmin();
    SupportTicket ticket =
        supportTicketRepository
            .findById(ticketId)
            .orElseThrow(() -> new AppException(ErrorCode.ERR_TICKET_NOT_FOUND));

    String oldStatus = ticket.getStatus();
    if (request.getStatus() != null) {
      ticket.setStatus(request.getStatus().name());
      if (request.getStatus().isFinal()) {
        ticket.setResolvedAt(LocalDateTime.now());
      }
    }
    ticket.setHandledBy(staff);
    if (request.getResolutionNote() != null && !request.getResolutionNote().isBlank()) {
      ticket.setResolutionNote(request.getResolutionNote().trim());
    }
    SupportTicket saved = supportTicketRepository.save(ticket);
    if (saved.getUser() != null && notificationRepository != null) {
      String note =
          saved.getResolutionNote() != null && !saved.getResolutionNote().isBlank()
              ? " — Ghi chú: " + saved.getResolutionNote()
              : "";
      notificationRepository.save(
          Notification.builder()
              .user(saved.getUser())
              .title("Cập nhật phiếu hỗ trợ #" + saved.getTicketId())
              .content("Phiếu hỗ trợ của bạn đã chuyển sang trạng thái " + saved.getStatus() + note)
              .isRead(false)
              .build());
    }
    if (auditLogRepository != null) {
      auditLogRepository.log(
          staff, "UPDATE_SUPPORT_TICKET", "SupportTicket", saved.getTicketId(), oldStatus, saved.getStatus());
    }
    log.info("Staff {} updated ticket {}", staff.getUserId(), ticketId);
    return supportTicketMapper.toResponse(saved);
  }

  private Specification<SupportTicket> buildSpecification(
      String status, String priority, String search) {
    validateStatusFilter(status);
    validatePriorityFilter(priority);

    return (root, query, cb) -> {
      List<Predicate> predicates = new ArrayList<>();
      if (status != null && !status.isBlank()) {
        String normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
        if ("WAITING".equals(normalizedStatus)) {
          predicates.add(
              cb.upper(root.get("status"))
                  .in(TicketStatus.OPEN.name(), TicketStatus.IN_PROGRESS.name()));
        } else if ("REJECTED".equals(normalizedStatus)) {
          predicates.add(
              cb.upper(root.get("status"))
                  .in(TicketStatus.CLOSED.name(), TicketStatus.REJECTED.name()));
        } else {
          predicates.add(cb.equal(cb.upper(root.get("status")), normalizedStatus));
        }
      }
      if (priority != null && !priority.isBlank()) {
        predicates.add(cb.equal(cb.upper(root.get("priority")), priority.trim().toUpperCase()));
      }
      if (search != null && !search.isBlank()) {
        query.distinct(true);
        Join<SupportTicket, User> userJoin = root.join("user", JoinType.LEFT);
        String like = "%" + search.trim().toLowerCase() + "%";
        predicates.add(
            cb.or(
                cb.like(cb.lower(root.get("subject")), like),
                cb.like(cb.lower(root.get("description")), like),
                cb.like(cb.lower(userJoin.get("fullName")), like),
                cb.like(cb.lower(userJoin.get("email")), like),
                cb.like(cb.lower(userJoin.get("phone")), like)));
      }
      return cb.and(predicates.toArray(new Predicate[0]));
    };
  }

  private static String normalizePriority(String priority) {
    if (priority == null || priority.isBlank()) {
      return TicketPriority.MEDIUM.name();
    }
    try {
      return TicketPriority.valueOf(priority.trim().toUpperCase()).name();
    } catch (IllegalArgumentException ex) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Mức ưu tiên không hợp lệ (LOW | MEDIUM | HIGH | URGENT).");
    }
  }

  private static void validateStatusFilter(String status) {
    if (status == null || status.isBlank()) {
      return;
    }
    String normalized = status.trim().toUpperCase(Locale.ROOT);
    if ("WAITING".equals(normalized) || "REJECTED".equals(normalized)) {
      return;
    }
    try {
      TicketStatus.valueOf(normalized);
    } catch (IllegalArgumentException ex) {
      throw new AppException(ErrorCode.ERR_TICKET_INVALID_STATUS);
    }
  }

  private static void validatePriorityFilter(String priority) {
    if (priority == null || priority.isBlank()) {
      return;
    }
    try {
      TicketPriority.valueOf(priority.trim().toUpperCase());
    } catch (IllegalArgumentException ex) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Mức ưu tiên không hợp lệ (LOW | MEDIUM | HIGH | URGENT).");
    }
  }
}
