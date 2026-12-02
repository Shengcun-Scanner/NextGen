package com.wedbackendservice.nextgen.module.voucher.service;

import com.wedbackendservice.nextgen.core.dto.PageResponse;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.util.DateTimeUtil;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.voucher.dto.client.response.ActivePromotionResponse;
import com.wedbackendservice.nextgen.module.voucher.dto.client.response.ActivePromotionVariantResponse;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.request.CreatePromotionRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.request.PromotionVariantItemRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.request.UpdatePromotionStatusRequest;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.response.AdminPromotionItemResponse;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.response.CreatePromotionResponse;
import com.wedbackendservice.nextgen.module.voucher.dto.portal.response.UpdatePromotionStatusResponse;
import com.wedbackendservice.nextgen.module.voucher.entity.Promotion;
import com.wedbackendservice.nextgen.module.voucher.entity.PromotionVariant;
import com.wedbackendservice.nextgen.module.voucher.enums.PromotionStatus;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class PromotionsService {

  private final SecurityHelper securityHelper;
  private final PromotionRepository promotionRepository;
  private final PromotionVariantRepository promotionVariantRepository;
  private final ProductVariantRepository productVariantRepository;
  private final InventoryRepository inventoryRepository;
  private final AuditLogRepository auditLogRepository;

  private LocalDateTime parseIsoDateTime(String text, String fieldName) {
    return DateTimeUtil.parseIsoDateTime(text, fieldName, false);
  }

  private BigDecimal resolveListPrice(ProductVariant v) {
    if (v == null) {
      return BigDecimal.ZERO;
    }
    if (v.getCompareAtPrice() != null && v.getCompareAtPrice().compareTo(BigDecimal.ZERO) > 0) {
      return v.getCompareAtPrice();
    }
    return v.getPrice() != null ? v.getPrice() : BigDecimal.ZERO;
  }

  private Map<Long, List<ActivePromotionVariantResponse>> mapVariantsByPromotionIds(
      List<Long> promoIds) {
    if (promoIds == null || promoIds.isEmpty()) {
      return Map.of();
    }
    List<PromotionVariant> allPvs =
        promotionVariantRepository.findByPromotionIdInWithVariantAndProduct(promoIds);
    if (allPvs.isEmpty()) {
      return Map.of();
    }
    List<Long> variantIds =
        allPvs.stream()
            .map(PromotionVariant::getVariant)
            .filter(v -> v != null && v.getVariantId() != null)
            .map(ProductVariant::getVariantId)
            .distinct()
            .toList();
    Map<Long, Integer> availByVariantId =
        variantIds.isEmpty()
            ? Map.of()
            : inventoryRepository.findByVariant_VariantIdIn(variantIds).stream()
                .filter(inv -> inv.getVariant() != null)
                .collect(
                    Collectors.toMap(
                        inv -> inv.getVariant().getVariantId(),
                        Inventory::getAvailableQty,
                        (a, b) -> a));

    Map<Long, List<ActivePromotionVariantResponse>> result = new java.util.HashMap<>();
    for (PromotionVariant pv : allPvs) {
      ProductVariant v = pv.getVariant();
      if (v == null || pv.getPromotion() == null) continue;
      Product prod = v.getProduct();

      BigDecimal listPrice = resolveListPrice(v);
      BigDecimal promoPrice = pv.getPromoPrice() != null ? pv.getPromoPrice() : listPrice;

      int discountPercent = 0;
      if (listPrice.compareTo(BigDecimal.ZERO) > 0 && promoPrice.compareTo(listPrice) < 0) {
        discountPercent =
            listPrice
                .subtract(promoPrice)
                .multiply(BigDecimal.valueOf(100))
                .divide(listPrice, 0, RoundingMode.HALF_UP)
                .intValue();
      }

      ActivePromotionVariantResponse item =
          ActivePromotionVariantResponse.builder()
              .promoVariantId(pv.getPromoVariantId())
              .variantId(v.getVariantId())
              .productId(prod != null ? prod.getProductId() : null)
              .productName(prod != null ? prod.getProductName() : null)
              .sku(v.getSku())
              .color(v.getColor())
              .romGb(v.getRomGb())
              .listPrice(listPrice)
              .promoPrice(promoPrice)
              .discountPercent(discountPercent)
              .availableQty(availByVariantId.getOrDefault(v.getVariantId(), 0))
              .build();

      result.computeIfAbsent(pv.getPromotion().getPromotionId(), k -> new ArrayList<>()).add(item);
    }
    return result;
  }

  /** API 6.1: [GET] /api/v1/promotions/active — Danh sách Flash Sale đang diễn ra (Public) */
  @Transactional(readOnly = true)
  public List<ActivePromotionResponse> getActivePromotions() {
    LocalDateTime now = LocalDateTime.now();
    List<Promotion> promotions = promotionRepository.findActivePromotions(now);
    List<Long> promoIds = promotions.stream().map(Promotion::getPromotionId).toList();
    Map<Long, List<ActivePromotionVariantResponse>> variantsByPromoId =
        mapVariantsByPromotionIds(promoIds);

    return promotions.stream()
        .map(
            p ->
                ActivePromotionResponse.builder()
                    .promotionId(p.getPromotionId())
                    .name(p.getName())
                    .description(p.getDescription())
                    .startAt(DateTimeUtil.formatIsoInstant(p.getStartDate()))
                    .endAt(DateTimeUtil.formatIsoInstant(p.getEndDate()))
                    .status(p.resolveStatus(now))
                    .variants(variantsByPromoId.getOrDefault(p.getPromotionId(), List.of()))
                    .build())
        .toList();
  }

  /** API 6.2: [GET] /api/v1/admin/promotions — Quản lý chiến dịch khuyến mãi (STAFF / ADMIN) */
  @Transactional(readOnly = true)
  public PageResponse<AdminPromotionItemResponse> getAdminPromotions(
      int page, int size, String status) {
    securityHelper.authenticateStaffOrAdmin();

    int safePage = Math.max(page, 1) - 1;
    int safeSize = (size <= 0 || size > 100) ? 10 : size;
    Pageable pageable =
        PageRequest.of(
            safePage,
            safeSize,
            Sort.by(Sort.Direction.DESC, "createdAt")
                .and(Sort.by(Sort.Direction.DESC, "promotionId")));

    LocalDateTime now = LocalDateTime.now();

    Specification<Promotion> spec =
        (root, query, cb) -> {
          List<Predicate> predicates = new ArrayList<>();
          if (StringUtils.hasText(status) && !status.equalsIgnoreCase("ALL")) {
            String target = status.trim().toUpperCase();
            var upperStatus = cb.upper(cb.coalesce(root.get("status"), ""));
            var isNotPaused =
                cb.and(
                    cb.notEqual(upperStatus, PromotionStatus.PAUSED.name()),
                    cb.or(
                        cb.isNull(root.get("isActive")),
                        cb.isTrue(root.get("isActive")),
                        cb.equal(upperStatus, PromotionStatus.ENDED.name())));
            var isNotEnded =
                cb.and(
                    cb.notEqual(upperStatus, PromotionStatus.ENDED.name()),
                    cb.or(
                        cb.isNull(root.get("endDate")),
                        cb.greaterThanOrEqualTo(root.get("endDate"), now)));

            if (PromotionStatus.PAUSED.name().equals(target)) {
              predicates.add(
                  cb.or(
                      cb.equal(upperStatus, PromotionStatus.PAUSED.name()),
                      cb.and(
                          cb.isFalse(root.get("isActive")),
                          cb.notEqual(upperStatus, PromotionStatus.ENDED.name()))));
            } else if (PromotionStatus.ENDED.name().equals(target)) {
              predicates.add(isNotPaused);
              predicates.add(
                  cb.or(
                      cb.equal(upperStatus, PromotionStatus.ENDED.name()),
                      cb.and(
                          cb.isNotNull(root.get("endDate")),
                          cb.lessThan(root.get("endDate"), now))));
            } else if (PromotionStatus.UPCOMING.name().equals(target)) {
              predicates.add(isNotPaused);
              predicates.add(isNotEnded);
              predicates.add(cb.isNotNull(root.get("startDate")));
              predicates.add(cb.greaterThan(root.get("startDate"), now));
            } else if (PromotionStatus.ACTIVE.name().equals(target)) {
              predicates.add(isNotPaused);
              predicates.add(isNotEnded);
              predicates.add(
                  cb.or(
                      cb.isNull(root.get("startDate")),
                      cb.lessThanOrEqualTo(root.get("startDate"), now)));
            } else {
              predicates.add(cb.equal(upperStatus, target));
            }
          }
          return cb.and(predicates.toArray(new Predicate[0]));
        };

    Page<Promotion> pageResult = promotionRepository.findAll(spec, pageable);
    List<Promotion> promotions = pageResult.getContent();
    List<Long> promoIds = promotions.stream().map(Promotion::getPromotionId).toList();
    Map<Long, List<ActivePromotionVariantResponse>> variantsByPromoId =
        mapVariantsByPromotionIds(promoIds);

    List<AdminPromotionItemResponse> items =
        promotions.stream()
            .map(
                p -> {
                  List<ActivePromotionVariantResponse> variantResponses =
                      variantsByPromoId.getOrDefault(p.getPromotionId(), List.of());
                  String createdByName = "Admin";
                  if (p.getCreatedBy() != null) {
                    createdByName =
                        p.getCreatedBy().getFullName() != null
                            ? p.getCreatedBy().getFullName()
                                + " ("
                                + (p.getCreatedBy().getRole() != null
                                    ? p.getCreatedBy().getRole().name()
                                    : "Admin")
                                + ")"
                            : "Admin";
                  }

                  return AdminPromotionItemResponse.builder()
                      .promotionId(p.getPromotionId())
                      .name(p.getName())
                      .description(p.getDescription())
                      .startAt(DateTimeUtil.formatIsoInstant(p.getStartDate()))
                      .endAt(DateTimeUtil.formatIsoInstant(p.getEndDate()))
                      .status(p.resolveStatus(now))
                      .appliedVariantsCount(variantResponses.size())
                      .createdBy(createdByName)
                      .createdAt(DateTimeUtil.formatIsoInstant(p.getCreatedAt()))
                      .variants(variantResponses)
                      .build();
                })
            .toList();

    return PageResponse.<AdminPromotionItemResponse>builder()
        .content(items)
        .page(pageResult.getNumber() + 1)
        .size(pageResult.getSize())
        .totalElements(pageResult.getTotalElements())
        .totalPages(pageResult.getTotalPages())
        .hasNext(pageResult.hasNext())
        .build();
  }

  /** API 6.3: [POST] /api/v1/admin/promotions — Tạo mới chiến dịch Flash Sale (STAFF / ADMIN) */
  @Transactional
  public CreatePromotionResponse createPromotion(CreatePromotionRequest request) {
    User currentUser = securityHelper.authenticateStaffOrAdmin();

    LocalDateTime startAt = parseIsoDateTime(request.getStartAt(), "startAt");
    LocalDateTime endAt = parseIsoDateTime(request.getEndAt(), "endAt");

    if (startAt != null && endAt != null && !startAt.isBefore(endAt)) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Thời gian bắt đầu (startAt) phải trước thời gian kết thúc (endAt)!");
    }

    // Validate variants & prices
    List<ProductVariant> variants = new ArrayList<>();
    List<BigDecimal> promoPrices = new ArrayList<>();
    Set<Long> seenVariantIds = new HashSet<>();

    Map<Long, ProductVariant> variantById =
        productVariantRepository
            .findAllById(
                request.getVariants().stream()
                    .map(PromotionVariantItemRequest::getVariantId)
                    .toList())
            .stream()
            .collect(Collectors.toMap(ProductVariant::getVariantId, v -> v));

    for (PromotionVariantItemRequest item : request.getVariants()) {
      if (!seenVariantIds.add(item.getVariantId())) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Biến thể ID " + item.getVariantId() + " bị trùng lặp trong cùng chiến dịch!");
      }
      ProductVariant pv = variantById.get(item.getVariantId());
      if (pv == null) {
        throw new AppException(
            ErrorCode.ERR_VARIANT_NOT_FOUND,
            "Không tìm thấy biến thể sản phẩm ID " + item.getVariantId() + "!");
      }

      BigDecimal currentSellingPrice = pv.getPrice();
      if (item.getPromoPrice() == null
          || item.getPromoPrice().compareTo(BigDecimal.ZERO) <= 0
          || currentSellingPrice == null
          || item.getPromoPrice().compareTo(currentSellingPrice) >= 0) {
        throw new AppException(
            ErrorCode.ERR_PROMO_PRICE_INVALID,
            String.format(
                "Giá khuyến mãi (%sđ) phải lớn hơn 0 và nhỏ hơn giá đang bán hiện hành (%sđ) của biến thể ID %d!",
                item.getPromoPrice() != null ? item.getPromoPrice().toPlainString() : "null",
                currentSellingPrice != null ? currentSellingPrice.toPlainString() : "0",
                pv.getVariantId()));
      }

      variants.add(pv);
      promoPrices.add(item.getPromoPrice());
    }

    String initialStatus =
        StringUtils.hasText(request.getStatus())
            ? request.getStatus().trim().toUpperCase()
            : PromotionStatus.UPCOMING.name();
    if (!PromotionStatus.ENDED.name().equalsIgnoreCase(initialStatus)) {
      validateNoOverlappingPromotion(variants, startAt, endAt, null);
    }

    Promotion promotion =
        Promotion.builder()
            .promotionName(request.getName().trim())
            .description(request.getDescription())
            .startDate(startAt)
            .endDate(endAt)
            .status(initialStatus)
            .isActive(
                !PromotionStatus.PAUSED.name().equalsIgnoreCase(initialStatus)
                    && !PromotionStatus.ENDED.name().equalsIgnoreCase(initialStatus))
            .createdBy(currentUser)
            .build();

    Promotion savedPromotion = promotionRepository.save(promotion);

    for (int i = 0; i < variants.size(); i++) {
      PromotionVariant pv =
          PromotionVariant.builder()
              .promotion(savedPromotion)
              .variant(variants.get(i))
              .promotionalPrice(promoPrices.get(i))
              .build();
      promotionVariantRepository.save(pv);
    }

    // Ghi Audit Log (D18)
    auditLogRepository.log(
        currentUser,
        "CREATE_PROMOTION",
        "Promotions",
        savedPromotion.getPromotionId(),
        null,
        "Tạo mới chiến dịch: "
            + savedPromotion.getName()
            + " kèm "
            + variants.size()
            + " biến thể");

    return CreatePromotionResponse.builder()
        .promotionId(savedPromotion.getPromotionId())
        .name(savedPromotion.getName())
        .appliedVariantsCount(variants.size())
        .status(savedPromotion.getStatus())
        .startAt(DateTimeUtil.formatIsoInstant(savedPromotion.getStartDate()))
        .endAt(DateTimeUtil.formatIsoInstant(savedPromotion.getEndDate()))
        .createdAt(
            DateTimeUtil.formatIsoInstant(
                savedPromotion.getCreatedAt() != null
                    ? savedPromotion.getCreatedAt()
                    : LocalDateTime.now()))
        .build();
  }

  /**
   * API 6.4: [PUT] /api/v1/admin/promotions/{id}/status — Cập nhật trạng thái chiến dịch khuyến mãi
   * (STAFF / ADMIN)
   */
  @Transactional
  public UpdatePromotionStatusResponse updatePromotionStatus(
      Long id, UpdatePromotionStatusRequest request) {
    User currentUser = securityHelper.authenticateStaffOrAdmin();

    Promotion promotion =
        promotionRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_PROMOTION_NOT_FOUND,
                        "Không tìm thấy chiến dịch khuyến mãi có ID " + id + "!"));

    String oldStatus = promotion.getStatus();
    String newStatus = request.getStatus().trim().toUpperCase();
    PromotionStatus targetStatus;
    try {
      targetStatus = PromotionStatus.valueOf(newStatus);
    } catch (IllegalArgumentException e) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Trạng thái chiến dịch không hợp lệ: " + newStatus);
    }

    LocalDateTime now = LocalDateTime.now();
    if (targetStatus == PromotionStatus.PAUSED || targetStatus == PromotionStatus.ENDED) {
      promotion.setStatus(targetStatus.name());
      promotion.setIsActive(false);
    } else {
      if (promotion.getEndDate() != null && !promotion.getEndDate().isAfter(now)) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Không thể kích hoạt chiến dịch đã qua thời gian kết thúc!");
      }
      if (targetStatus == PromotionStatus.ACTIVE
          && promotion.getStartDate() != null
          && promotion.getStartDate().isAfter(now)) {
        promotion.setStartDate(now);
      }
      List<ProductVariant> promoVariants =
          promotionVariantRepository.findByPromotion_PromotionId(id).stream()
              .map(PromotionVariant::getVariant)
              .filter(Objects::nonNull)
              .toList();
      if (!promoVariants.isEmpty()) {
        validateNoOverlappingPromotion(
            promoVariants, promotion.getStartDate(), promotion.getEndDate(), id);
      }
      promotion.setIsActive(true);
      promotion.setStatus(targetStatus.name());
      promotion.setStatus(promotion.resolveStatus(now));
    }
    promotion.setUpdatedAt(now);
    promotionRepository.save(promotion);

    // Ghi Audit Log (D18)
    auditLogRepository.log(
        currentUser,
        "UPDATE_PROMOTION_STATUS",
        "Promotions",
        promotion.getPromotionId(),
        oldStatus,
        promotion.getStatus()
            + (StringUtils.hasText(request.getReason()) ? " | Lý do: " + request.getReason() : ""));

    return UpdatePromotionStatusResponse.builder()
        .promotionId(promotion.getPromotionId())
        .status(promotion.getStatus())
        .updatedAt(DateTimeUtil.formatIsoInstant(promotion.getUpdatedAt()))
        .build();
  }

  @Transactional
  public void deletePromotion(Long id) {
    User currentUser = securityHelper.authenticateStaffOrAdmin();
    Promotion promotion =
        promotionRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.ERR_PROMOTION_NOT_FOUND,
                        "Không tìm thấy chiến dịch khuyến mãi có ID " + id + "!"));
    promotionVariantRepository.deleteByPromotion_PromotionId(id);
    promotionRepository.delete(promotion);
    auditLogRepository.log(
        currentUser, "DELETE_PROMOTION", "Promotions", id, promotion.getName(), "DELETED");
  }

  private void validateNoOverlappingPromotion(
      List<ProductVariant> variants,
      LocalDateTime startAt,
      LocalDateTime endAt,
      Long excludePromoId) {
    if (variants.isEmpty()) {
      return;
    }
    List<Long> variantIds = variants.stream().map(ProductVariant::getVariantId).toList();
    List<Long> productIds =
        variants.stream()
            .map(ProductVariant::getProduct)
            .filter(Objects::nonNull)
            .map(Product::getProductId)
            .distinct()
            .toList();
    if (productIds.isEmpty()) {
      productIds = List.of(-1L);
    }

    List<PromotionVariant> conflicts =
        promotionVariantRepository.findConflictingPromotionVariants(
            variantIds, productIds, excludePromoId, LocalDateTime.now(), startAt, endAt);
    if (!conflicts.isEmpty()) {
      PromotionVariant conflict = conflicts.get(0);
      ProductVariant cv = conflict.getVariant();
      String prodName = cv.getProduct() != null ? cv.getProduct().getProductName() : cv.getSku();
      Promotion cp = conflict.getPromotion();
      String endStr =
          cp.getEndDate() != null
              ? DateTimeUtil.formatIsoInstant(cp.getEndDate())
              : "không giới hạn";
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          String.format(
              "Sản phẩm '%s' đang tham gia chiến dịch '%s' (kết thúc: %s). Không thể cộng dồn 2 chiến dịch khuyến mãi cùng lúc!",
              prodName, cp.getName(), endStr));
    }
  }
}
