package com.wedbackendservice.nextgen.module.product.service;

import com.wedbackendservice.nextgen.core.dto.session.UploadSessionData;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.core.util.DateTimeUtil;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.service.MinioStorageService;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductCompareResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductDetailResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductFeaturedResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductListResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductRelatedResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductSummaryResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.VariantSchemaField;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.CreateProductRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.CreateVariantRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductStatusRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateVariantRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.AdminProductDetailResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.CreateProductResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.UpdateProductResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.UpdateProductStatusResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.UpdateVariantResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.VariantCreatedResponse;
import com.wedbackendservice.nextgen.module.product.entity.Brand;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductImage;
import com.wedbackendservice.nextgen.module.product.entity.ProductSpec;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.mapper.ProductVariantMapper;
import com.wedbackendservice.nextgen.module.product.repository.BrandRepository;
import com.wedbackendservice.nextgen.module.product.repository.CategoryRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductImageRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductSpecRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.product.repository.ReviewRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.voucher.entity.Promotion;
import com.wedbackendservice.nextgen.module.voucher.entity.PromotionVariant;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductsService {

  private final ProductRepository productRepository;
  private final ProductVariantRepository productVariantRepository;
  private final ProductImageRepository productImageRepository;
  private final ProductSpecRepository productSpecRepository;
  private final InventoryRepository inventoryRepository;
  private final CategoryRepository categoryRepository;
  private final BrandRepository brandRepository;
  private final PromotionRepository promotionRepository;
  private final PromotionVariantRepository promotionVariantRepository;
  private final AuditLogRepository auditLogRepository;
  private final OrderItemRepository orderItemRepository;
  private final ReviewRepository reviewRepository;
  private final InventoryTransactionRepository inventoryTransactionRepository;
  private final SecurityHelper securityHelper;
  private final TokenRedisService tokenRedisService;
  private final MinioStorageService minioStorageService;
  private final ProductVariantMapper productVariantMapper;

  private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_DATE_TIME;

  private Map<Long, Integer> getSoldCountMap(Collection<Long> productIds) {
    if (productIds == null || productIds.isEmpty()) return Map.of();
    return orderItemRepository.countSoldByProductIds(productIds).stream()
        .filter(r -> r != null && r[0] != null && r[1] != null)
        .collect(Collectors.toMap(r -> (Long) r[0], r -> ((Number) r[1]).intValue(), (a, b) -> a));
  }

  public record ProductRatingStat(Double rating, Integer reviewCount) {}

  private Map<Long, ProductRatingStat> getRatingStatsMap(Collection<Long> productIds) {
    if (productIds == null || productIds.isEmpty()) return Map.of();
    return reviewRepository.findRatingStatsByProductIds(productIds).stream()
        .filter(r -> r != null && r[0] != null)
        .collect(
            Collectors.toMap(
                r -> ((Number) r[0]).longValue(),
                r -> {
                  int count = r[1] != null ? ((Number) r[1]).intValue() : 0;
                  double avg = r[2] != null ? ((Number) r[2]).doubleValue() : 0.0;
                  double rounded = Math.round(avg * 10.0) / 10.0;
                  return new ProductRatingStat(rounded, count);
                },
                (a, b) -> a));
  }

  // Smart search intent parsing delegated to ProductSmartSearchParser

  // =========================================================================
  // 4.1 GET /api/v1/products - Danh sách sản phẩm cho khách hàng
  // =========================================================================
  @Transactional(readOnly = true)
  public ProductListResponse getProducts(
      int page,
      int limit,
      String search,
      Long brandId,
      Long categoryId,
      BigDecimal minPrice,
      BigDecimal maxPrice,
      Integer ram,
      Integer rom,
      String sortBy) {
    return fetchProductsInternal(
        page,
        limit,
        search,
        brandId,
        categoryId,
        minPrice,
        maxPrice,
        ram,
        rom,
        "ACTIVE",
        sortBy,
        false);
  }

  // =========================================================================
  // 4.10 GET /api/v1/admin/products - Danh sách sản phẩm cho quản trị viên (Portal)
  // =========================================================================
  @Transactional(readOnly = true)
  public ProductListResponse getAdminProducts(
      int page,
      int limit,
      String search,
      Long brandId,
      Long categoryId,
      BigDecimal minPrice,
      BigDecimal maxPrice,
      Integer ram,
      Integer rom,
      String status,
      String sortBy) {
    securityHelper.authenticateStaffOrAdmin();
    return fetchProductsInternal(
        page,
        limit,
        search,
        brandId,
        categoryId,
        minPrice,
        maxPrice,
        ram,
        rom,
        status,
        sortBy,
        true);
  }

  private ProductListResponse fetchProductsInternal(
      int page,
      int limit,
      String search,
      Long brandId,
      Long categoryId,
      BigDecimal minPrice,
      BigDecimal maxPrice,
      Integer ram,
      Integer rom,
      String status,
      String sortBy,
      boolean isAdmin) {
    int pageNumber = Math.max(1, page);
    int pageSize = Math.min(50, Math.max(1, limit));

    List<Category> allCategories = categoryRepository.findAll();
    ProductSmartSearchParser.SmartSearchIntent parsed =
        ProductSmartSearchParser.parseSmartSearch(search, allCategories);
    Long effectiveCategoryId = categoryId != null ? categoryId : parsed.detectedCategoryId();
    Set<Long> visibleCategoryIds =
        !isAdmin
            ? CategoryVisibilityHelper.resolveVisibleCategoryIds(allCategories)
            : Collections.emptySet();
    Set<Long> filterSubtreeIds =
        effectiveCategoryId != null
            ? CategoryVisibilityHelper.resolveSubtreeCategoryIds(
                allCategories, effectiveCategoryId, !isAdmin)
            : null;
    BigDecimal effectiveMinPrice = minPrice != null ? minPrice : parsed.detectedMinPrice();
    BigDecimal effectiveMaxPrice = maxPrice != null ? maxPrice : parsed.detectedMaxPrice();
    Integer effectiveRam = ram != null ? ram : parsed.detectedRam();
    Integer effectiveRom = rom != null ? rom : parsed.detectedRom();
    String effectiveSortBy =
        ((sortBy == null || "newest".equalsIgnoreCase(sortBy)) && parsed.suggestedSort() != null)
            ? parsed.suggestedSort()
            : sortBy;

    Specification<Product> spec =
        (root, query, cb) -> {
          List<Predicate> predicates = new ArrayList<>();
          if (!isAdmin) {
            predicates.add(cb.equal(root.get("status"), "ACTIVE"));
          } else if (status != null
              && !status.isBlank()
              && !"ALL".equalsIgnoreCase(status.trim())) {
            predicates.add(cb.equal(root.get("status"), status.trim().toUpperCase()));
          }

          var categoryJoin = root.join("category", jakarta.persistence.criteria.JoinType.LEFT);
          var parentCategoryJoin =
              categoryJoin.join("parent", jakarta.persistence.criteria.JoinType.LEFT);
          var brandJoin = root.join("brand", jakarta.persistence.criteria.JoinType.LEFT);

          if (!isAdmin) {
            if (visibleCategoryIds.isEmpty()) {
              predicates.add(cb.disjunction());
            } else {
              predicates.add(categoryJoin.get("categoryId").in(visibleCategoryIds));
            }
          }

          if (brandId != null) {
            predicates.add(cb.equal(brandJoin.get("brandId"), brandId));
          }
          if (effectiveCategoryId != null) {
            if (filterSubtreeIds.isEmpty()) {
              predicates.add(cb.disjunction());
            } else {
              predicates.add(categoryJoin.get("categoryId").in(filterSubtreeIds));
            }
          }

          // Nhu cầu sử dụng (Gaming, Văn phòng, Đồ họa, Camera, Pin...)
          if (!parsed.requirementKeywords().isEmpty()) {
            List<Predicate> reqOrPredicates = new ArrayList<>();
            for (String kw : parsed.requirementKeywords()) {
              String pattern = "%" + kw.toLowerCase() + "%";
              reqOrPredicates.add(cb.like(cb.lower(root.get("productName")), pattern));
              reqOrPredicates.add(
                  cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pattern));
              reqOrPredicates.add(
                  cb.like(cb.lower(cb.coalesce(categoryJoin.get("categoryName"), "")), pattern));

              Subquery<Long> specSub = query.subquery(Long.class);
              var specRoot = specSub.from(ProductSpec.class);
              specSub
                  .select(specRoot.get("product").get("productId"))
                  .where(
                      cb.equal(specRoot.get("product").get("productId"), root.get("productId")),
                      cb.or(
                          cb.like(cb.lower(cb.coalesce(specRoot.get("specName"), "")), pattern),
                          cb.like(cb.lower(cb.coalesce(specRoot.get("specValue"), "")), pattern)));
              reqOrPredicates.add(cb.exists(specSub));
            }
            predicates.add(cb.or(reqOrPredicates.toArray(new Predicate[0])));
          }

          // Tìm theo các từ khóa gốc còn lại (Tên SP, Slug, Mô tả, Hãng, Danh mục, SKU, Specs)
          if (!parsed.coreTokens().isEmpty()) {
            for (String token : parsed.coreTokens()) {
              String pattern = "%" + token.toLowerCase() + "%";
              String asciiPattern = "%" + ProductSmartSearchParser.stripAccents(token) + "%";

              Subquery<Long> varSub = query.subquery(Long.class);
              var varRoot = varSub.from(ProductVariant.class);
              varSub
                  .select(varRoot.get("product").get("productId"))
                  .where(
                      cb.equal(varRoot.get("product").get("productId"), root.get("productId")),
                      cb.or(
                          cb.like(cb.lower(cb.coalesce(varRoot.get("sku"), "")), pattern),
                          cb.like(cb.lower(cb.coalesce(varRoot.get("color"), "")), pattern),
                          cb.like(cb.lower(cb.coalesce(varRoot.get("variantName"), "")), pattern),
                          cb.like(
                              cb.lower(cb.coalesce(varRoot.get("connectionType"), "")), pattern)));

              Subquery<Long> specSub = query.subquery(Long.class);
              var specRoot = specSub.from(ProductSpec.class);
              specSub
                  .select(specRoot.get("product").get("productId"))
                  .where(
                      cb.equal(specRoot.get("product").get("productId"), root.get("productId")),
                      cb.or(
                          cb.like(cb.lower(cb.coalesce(specRoot.get("specName"), "")), pattern),
                          cb.like(cb.lower(cb.coalesce(specRoot.get("specValue"), "")), pattern)));

              predicates.add(
                  cb.or(
                      cb.like(cb.lower(root.get("productName")), pattern),
                      cb.like(cb.lower(cb.coalesce(root.get("slug"), "")), asciiPattern),
                      cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pattern),
                      cb.like(cb.lower(cb.coalesce(brandJoin.get("brandName"), "")), pattern),
                      cb.like(cb.lower(cb.coalesce(brandJoin.get("slug"), "")), asciiPattern),
                      cb.like(cb.lower(cb.coalesce(categoryJoin.get("categoryName"), "")), pattern),
                      cb.like(cb.lower(cb.coalesce(categoryJoin.get("slug"), "")), asciiPattern),
                      cb.like(
                          cb.lower(cb.coalesce(parentCategoryJoin.get("categoryName"), "")),
                          pattern),
                      cb.like(
                          cb.lower(cb.coalesce(parentCategoryJoin.get("slug"), "")), asciiPattern),
                      cb.exists(varSub),
                      cb.exists(specSub)));
            }
          }

          if (effectiveMinPrice != null
              || effectiveMaxPrice != null
              || effectiveRam != null
              || effectiveRom != null) {
            Subquery<Long> subquery = query.subquery(Long.class);
            var variantRoot = subquery.from(ProductVariant.class);
            List<Predicate> variantPredicates = new ArrayList<>();
            variantPredicates.add(
                cb.equal(variantRoot.get("product").get("productId"), root.get("productId")));
            if (!isAdmin) {
              variantPredicates.add(cb.equal(variantRoot.get("status"), "ACTIVE"));
            }

            if (effectiveMinPrice != null || effectiveMaxPrice != null) {
              LocalDateTime now = LocalDateTime.now();
              List<Predicate> regularPricePreds = new ArrayList<>();
              List<Predicate> promoPricePreds = new ArrayList<>();

              Subquery<Long> promoSubquery = query.subquery(Long.class);
              var pvRoot = promoSubquery.from(PromotionVariant.class);
              var promoJoin = pvRoot.join("promotion");
              promoPricePreds.add(
                  cb.equal(pvRoot.get("variant").get("variantId"), variantRoot.get("variantId")));
              promoPricePreds.add(cb.isTrue(promoJoin.get("isActive")));
              promoPricePreds.add(
                  cb.or(
                      cb.isNull(promoJoin.get("status")),
                      cb.not(cb.upper(promoJoin.get("status")).in("PAUSED", "ENDED"))));
              promoPricePreds.add(
                  cb.or(
                      cb.isNull(promoJoin.get("startDate")),
                      cb.lessThanOrEqualTo(promoJoin.get("startDate"), now)));
              promoPricePreds.add(
                  cb.or(
                      cb.isNull(promoJoin.get("endDate")),
                      cb.greaterThanOrEqualTo(promoJoin.get("endDate"), now)));
              promoPricePreds.add(cb.isNotNull(pvRoot.get("promotionalPrice")));

              if (effectiveMinPrice != null) {
                regularPricePreds.add(
                    cb.greaterThanOrEqualTo(variantRoot.get("price"), effectiveMinPrice));
                promoPricePreds.add(
                    cb.greaterThanOrEqualTo(pvRoot.get("promotionalPrice"), effectiveMinPrice));
              }
              if (effectiveMaxPrice != null) {
                regularPricePreds.add(
                    cb.lessThanOrEqualTo(variantRoot.get("price"), effectiveMaxPrice));
                promoPricePreds.add(
                    cb.lessThanOrEqualTo(pvRoot.get("promotionalPrice"), effectiveMaxPrice));
              }

              promoSubquery
                  .select(pvRoot.get("promoVariantId"))
                  .where(promoPricePreds.toArray(new Predicate[0]));

              variantPredicates.add(
                  cb.or(
                      cb.and(regularPricePreds.toArray(new Predicate[0])),
                      cb.exists(promoSubquery)));
            }
            if (effectiveRam != null) {
              variantPredicates.add(cb.equal(variantRoot.get("ramGb"), effectiveRam));
            }
            if (effectiveRom != null) {
              variantPredicates.add(cb.equal(variantRoot.get("romGb"), effectiveRom));
            }

            subquery
                .select(variantRoot.get("product").get("productId"))
                .where(variantPredicates.toArray(new Predicate[0]));
            predicates.add(cb.exists(subquery));
          }

          return cb.and(predicates.toArray(new Predicate[0]));
        };

    boolean isBestSellerSort =
        "best_seller".equalsIgnoreCase(effectiveSortBy)
            || "bestSeller".equalsIgnoreCase(effectiveSortBy);
    boolean isDiscountSort =
        "discount_desc".equalsIgnoreCase(effectiveSortBy)
            || "discountDesc".equalsIgnoreCase(effectiveSortBy);
    boolean isRatingSort =
        "rating_desc".equalsIgnoreCase(effectiveSortBy)
            || "ratingDesc".equalsIgnoreCase(effectiveSortBy)
            || "rating".equalsIgnoreCase(effectiveSortBy);
    boolean isComputedSort = isBestSellerSort || isDiscountSort || isRatingSort;

    List<Product> products;
    long totalItems;
    int totalPages;
    Map<Long, Integer> preloadedSoldMap = null;
    Map<Long, ProductRatingStat> preloadedRatingMap = null;
    Map<Long, List<ProductVariant>> preloadedVariantsByProduct = null;

    if (isComputedSort) {
      List<Product> allMatching = new ArrayList<>(productRepository.findAll(spec));
      totalItems = allMatching.size();
      totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / pageSize);
      if (allMatching.isEmpty()) {
        products = Collections.emptyList();
      } else {
        List<Long> allProductIds = allMatching.stream().map(Product::getProductId).toList();
        if (isBestSellerSort) {
          preloadedSoldMap = getSoldCountMap(allProductIds);
        } else if (isRatingSort) {
          preloadedRatingMap = getRatingStatsMap(allProductIds);
        } else if (isDiscountSort) {
          List<ProductVariant> allVariants =
              isAdmin
                  ? productVariantRepository.findByProduct_ProductIdIn(allProductIds)
                  : productVariantRepository.findByProduct_ProductIdInAndStatus(
                      allProductIds, "ACTIVE");
          preloadedVariantsByProduct =
              allVariants.stream().collect(Collectors.groupingBy(v -> v.getProduct().getProductId()));
        }

        sortMatchingProducts(
            allMatching,
            isBestSellerSort,
            isRatingSort,
            isDiscountSort,
            preloadedSoldMap,
            preloadedRatingMap,
            preloadedVariantsByProduct);

        int fromIndex = Math.min((pageNumber - 1) * pageSize, allMatching.size());
        int toIndex = Math.min(fromIndex + pageSize, allMatching.size());
        products = allMatching.subList(fromIndex, toIndex);
      }
    } else {
      Sort sort = Sort.by(Sort.Direction.DESC, "createdAt");
      if ("priceAsc".equalsIgnoreCase(effectiveSortBy)
          || "price_asc".equalsIgnoreCase(effectiveSortBy)) {
        sort = Sort.by(Sort.Direction.ASC, "basePrice");
      } else if ("priceDesc".equalsIgnoreCase(effectiveSortBy)
          || "price_desc".equalsIgnoreCase(effectiveSortBy)) {
        sort = Sort.by(Sort.Direction.DESC, "basePrice");
      } else if ("newest".equalsIgnoreCase(effectiveSortBy)) {
        sort = Sort.by(Sort.Direction.DESC, "createdAt");
      }

      Pageable pageable = PageRequest.of(pageNumber - 1, pageSize, sort);
      Page<Product> pagedProducts = productRepository.findAll(spec, pageable);
      products = pagedProducts.getContent();
      totalItems = pagedProducts.getTotalElements();
      totalPages = pagedProducts.getTotalPages();
    }

    if (products.isEmpty()) {
      return ProductListResponse.builder()
          .items(Collections.emptyList())
          .pagination(
              ProductListResponse.PaginationInfo.builder()
                  .currentPage(pageNumber)
                  .pageSize(pageSize)
                  .totalItems(totalItems)
                  .totalPages(totalPages)
                  .build())
          .build();
    }

    List<Long> productIds = products.stream().map(Product::getProductId).toList();

    // Batch load variants: admin gets ALL variants (ACTIVE + INACTIVE), client gets ACTIVE only
    Map<Long, List<ProductVariant>> variantsByProduct;
    List<ProductVariant> variants;
    if (preloadedVariantsByProduct != null) {
      Map<Long, List<ProductVariant>> cachedVariantsByProduct = preloadedVariantsByProduct;
      variantsByProduct = cachedVariantsByProduct;
      variants =
          productIds.stream()
              .flatMap(pid -> cachedVariantsByProduct.getOrDefault(pid, List.of()).stream())
              .toList();
    } else {
      variants =
          isAdmin
              ? productVariantRepository.findByProduct_ProductIdIn(productIds)
              : productVariantRepository.findByProduct_ProductIdInAndStatus(productIds, "ACTIVE");
      variantsByProduct =
          variants.stream().collect(Collectors.groupingBy(v -> v.getProduct().getProductId()));
    }

    // Batch load primary images
    List<ProductImage> images = productImageRepository.findByProduct_ProductIdIn(productIds);
    Map<Long, List<ProductImage>> imagesByProduct =
        images.stream().collect(Collectors.groupingBy(img -> img.getProduct().getProductId()));

    // Batch load inventories for variants
    List<Long> variantIds = variants.stream().map(ProductVariant::getVariantId).toList();
    List<Inventory> inventories =
        variantIds.isEmpty()
            ? Collections.emptyList()
            : inventoryRepository.findByVariant_VariantIdIn(variantIds);
    Map<Long, Inventory> inventoryByVariant =
        inventories.stream()
            .collect(
                Collectors.toMap(inv -> inv.getVariant().getVariantId(), inv -> inv, (a, b) -> a));

    Map<Long, Integer> soldMap =
        preloadedSoldMap != null ? preloadedSoldMap : getSoldCountMap(productIds);
    Map<Long, ProductRatingStat> ratingMap =
        preloadedRatingMap != null ? preloadedRatingMap : getRatingStatsMap(productIds);

    List<ProductSummaryResponse> items = new ArrayList<>();
    for (Product product : products) {
      List<ProductVariant> pVariants =
          variantsByProduct.getOrDefault(product.getProductId(), Collections.emptyList());

      BigDecimal minP =
          pVariants.stream()
              .map(ProductVariant::getPrice)
              .filter(Objects::nonNull)
              .min(BigDecimal::compareTo)
              .orElse(product.getBasePrice());

      BigDecimal maxP =
          pVariants.stream()
              .map(ProductVariant::getPrice)
              .filter(Objects::nonNull)
              .max(BigDecimal::compareTo)
              .orElse(product.getBasePrice());

      List<String> availableColors =
          pVariants.stream()
              .map(ProductVariant::getColor)
              .filter(c -> c != null && !c.isBlank())
              .distinct()
              .toList();

      boolean isAvailable =
          !"INACTIVE".equalsIgnoreCase(product.getStatus())
              && pVariants.stream()
                  .anyMatch(
                      v -> {
                        Inventory inv = inventoryByVariant.get(v.getVariantId());
                        return inv != null
                            && inv.getAvailableQty() > 0
                            && "ACTIVE".equalsIgnoreCase(v.getStatus());
                      });

      // Primary image
      List<ProductImage> pImages =
          imagesByProduct.getOrDefault(product.getProductId(), Collections.emptyList());
      String primaryImage =
          pImages.stream()
              .filter(img -> Boolean.TRUE.equals(img.getIsPrimary()))
              .map(ProductImage::getImageUrl)
              .findFirst()
              .orElseGet(
                  () ->
                      pImages.stream()
                          .min(
                              Comparator.comparingInt(
                                  img ->
                                      img.getDisplayOrder() != null ? img.getDisplayOrder() : 9999))
                          .map(ProductImage::getImageUrl)
                          .orElse(product.getThumbnailUrl()));

      List<ProductDetailResponse.VariantDetailResponse> variantSummaries =
          pVariants.stream()
              .map(
                  v ->
                      productVariantMapper.toVariantDetailResponse(
                          v, inventoryByVariant.get(v.getVariantId())))
              .toList();

      items.add(
          ProductSummaryResponse.builder()
              .productId(product.getProductId())
              .name(product.getProductName())
              .brand(
                  product.getBrand() != null
                      ? ProductSummaryResponse.BrandSummary.builder()
                          .brandId(product.getBrand().getBrandId())
                          .name(product.getBrand().getBrandName())
                          .build()
                      : null)
              .category(toCategorySummary(product.getCategory()))
              .primaryImage(primaryImage)
              .minPrice(minP)
              .maxPrice(maxP)
              .totalVariants(pVariants.size())
              .soldCount(soldMap.getOrDefault(product.getProductId(), 0))
              .rating(
                  ratingMap
                      .getOrDefault(product.getProductId(), new ProductRatingStat(0.0, 0))
                      .rating())
              .reviewCount(
                  ratingMap
                      .getOrDefault(product.getProductId(), new ProductRatingStat(0.0, 0))
                      .reviewCount())
              .availableColors(availableColors)
              .isAvailable(isAvailable)
              .status(product.getStatus())
              .variants(variantSummaries)
              .build());
    }

    return ProductListResponse.builder()
        .items(items)
        .pagination(
            ProductListResponse.PaginationInfo.builder()
                .currentPage(pageNumber)
                .pageSize(pageSize)
                .totalItems(totalItems)
                .totalPages(totalPages)
                .build())
        .build();
  }

  private void sortMatchingProducts(
      List<Product> products,
      boolean isBestSellerSort,
      boolean isRatingSort,
      boolean isDiscountSort,
      Map<Long, Integer> soldMap,
      Map<Long, ProductRatingStat> ratingMap,
      Map<Long, List<ProductVariant>> variantsByProduct) {
    Comparator<Product> createdAtDesc =
        Comparator.comparing(
                Product::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Product::getProductId, Comparator.nullsLast(Comparator.reverseOrder()));

    if (isBestSellerSort) {
      products.sort(
          Comparator.comparingInt((Product p) -> soldMap.getOrDefault(p.getProductId(), 0))
              .reversed()
              .thenComparing(createdAtDesc));
      return;
    }

    if (isRatingSort) {
      products.sort(
          Comparator.comparingDouble(
                  (Product p) ->
                      ratingMap
                          .getOrDefault(p.getProductId(), new ProductRatingStat(0.0, 0))
                          .rating())
              .reversed()
              .thenComparing(createdAtDesc));
      return;
    }

    if (isDiscountSort) {
      Map<Long, Double> maxDiscountByProduct = new HashMap<>();
      for (Product p : products) {
        List<ProductVariant> pVariants =
            variantsByProduct.getOrDefault(p.getProductId(), Collections.emptyList());
        maxDiscountByProduct.put(p.getProductId(), resolveProductMaxDiscountPercent(pVariants));
      }
      products.sort(
          Comparator.comparingDouble(
                  (Product p) -> maxDiscountByProduct.getOrDefault(p.getProductId(), 0.0))
              .reversed()
              .thenComparing(createdAtDesc));
    }
  }

  private double resolveProductMaxDiscountPercent(List<ProductVariant> variants) {
    if (variants == null || variants.isEmpty()) {
      return 0.0;
    }
    double maxDiscount = 0.0;
    for (ProductVariant v : variants) {
      if (v.getCompareAtPrice() != null
          && v.getPrice() != null
          && v.getCompareAtPrice().compareTo(BigDecimal.ZERO) > 0
          && v.getCompareAtPrice().compareTo(v.getPrice()) > 0) {
        double discount =
            v.getCompareAtPrice()
                .subtract(v.getPrice())
                .multiply(BigDecimal.valueOf(100))
                .divide(v.getCompareAtPrice(), 4, RoundingMode.HALF_UP)
                .doubleValue();
        if (discount > maxDiscount) {
          maxDiscount = discount;
        }
      }
    }
    return maxDiscount;
  }

  // =========================================================================
  // 4.2 GET /api/v1/products/featured - Sản phẩm nổi bật
  // =========================================================================
  @Transactional(readOnly = true)
  public List<ProductFeaturedResponse> getFeaturedProducts(String type, int limit) {
    int maxItems = limit > 0 ? limit : 8;
    String featureType = (type != null && !type.isBlank()) ? type.toUpperCase() : "FLASH_SALE";

    if ("FLASH_SALE".equals(featureType)) {
      LocalDateTime now = LocalDateTime.now();
      List<Promotion> activePromotions = promotionRepository.findActivePromotions(now);
      if (!activePromotions.isEmpty()) {
        List<Long> promoIds = activePromotions.stream().map(Promotion::getPromotionId).toList();
        List<PromotionVariant> promoVariants =
            promotionVariantRepository.findByPromotionIdInWithVariantAndProduct(promoIds);

        // Filter active product & active variant
        Map<Long, List<PromotionVariant>> promoVariantsByProduct = new HashMap<>();
        for (PromotionVariant pv : promoVariants) {
          ProductVariant v = pv.getVariant();
          if (v != null
              && "ACTIVE".equalsIgnoreCase(v.getStatus())
              && CategoryVisibilityHelper.isProductEffectivelyVisible(v.getProduct())) {
            promoVariantsByProduct
                .computeIfAbsent(v.getProduct().getProductId(), k -> new ArrayList<>())
                .add(pv);
          }
        }

        List<ProductFeaturedResponse> featured = new ArrayList<>();
        List<Long> promoVariantIds =
            promoVariantsByProduct.values().stream()
                .flatMap(List::stream)
                .map(pv -> pv.getVariant().getVariantId())
                .distinct()
                .toList();
        Map<Long, Inventory> promoInventoryMap =
            promoVariantIds.isEmpty()
                ? Map.of()
                : inventoryRepository.findByVariant_VariantIdIn(promoVariantIds).stream()
                    .collect(
                        Collectors.toMap(i -> i.getVariant().getVariantId(), i -> i, (a, b) -> a));
        Map<Long, ProductRatingStat> promoRatingMap =
            getRatingStatsMap(promoVariantsByProduct.keySet());
        for (Map.Entry<Long, List<PromotionVariant>> entry : promoVariantsByProduct.entrySet()) {
          if (featured.size() >= maxItems) break;

          List<PromotionVariant> list = entry.getValue();
          // pick variant with highest discount or lowest promotional price
          PromotionVariant bestPv =
              list.stream()
                  .filter(pv -> pv.getPromotionalPrice() != null)
                  .min(Comparator.comparing(PromotionVariant::getPromotionalPrice))
                  .orElse(list.get(0));

          ProductVariant variant = bestPv.getVariant();
          Product product = variant.getProduct();
          Promotion promo = bestPv.getPromotion();

          BigDecimal originalPrice =
              variant.getCompareAtPrice() != null
                      && variant.getCompareAtPrice().compareTo(BigDecimal.ZERO) > 0
                  ? variant.getCompareAtPrice()
                  : variant.getPrice();
          BigDecimal salePrice = bestPv.getPromotionalPrice();

          int discountPercent = 0;
          if (originalPrice != null
              && originalPrice.compareTo(BigDecimal.ZERO) > 0
              && salePrice != null) {
            discountPercent =
                originalPrice
                    .subtract(salePrice)
                    .multiply(BigDecimal.valueOf(100))
                    .divide(originalPrice, 0, RoundingMode.HALF_UP)
                    .intValue();
          }

          Inventory inv = promoInventoryMap.get(variant.getVariantId());
          boolean inStock = inv != null && inv.getAvailableQty() > 0;

          String image =
              variant.getImageUrl() != null && !variant.getImageUrl().isBlank()
                  ? variant.getImageUrl()
                  : product.getThumbnailUrl();

          featured.add(
              ProductFeaturedResponse.builder()
                  .productId(product.getProductId())
                  .name(product.getProductName())
                  .primaryImage(image)
                  .originalPrice(originalPrice)
                  .salePrice(salePrice)
                  .discountPercent(Math.max(0, discountPercent))
                  .rating(
                      promoRatingMap
                          .getOrDefault(product.getProductId(), new ProductRatingStat(0.0, 0))
                          .rating())
                  .reviewCount(
                      promoRatingMap
                          .getOrDefault(product.getProductId(), new ProductRatingStat(0.0, 0))
                          .reviewCount())
                  .promotion(
                      promo != null
                          ? ProductFeaturedResponse.PromotionSummary.builder()
                              .promotionId(promo.getPromotionId())
                              .name(promo.getPromotionName())
                              .endAt(DateTimeUtil.formatIsoInstant(promo.getEndDate()))
                              .build()
                          : null)
                  .inStock(inStock)
                  .build());
        }

        if (!featured.isEmpty()) {
          return featured;
        }
      }
    }

    // BEST_SELLER or fallback when no active flash sales
    Set<Long> visibleCategoryIds =
        CategoryVisibilityHelper.resolveVisibleCategoryIds(categoryRepository.findAll());
    if (visibleCategoryIds.isEmpty()) {
      return Collections.emptyList();
    }

    List<Object[]> bestSellingIds =
        productRepository.findBestSellingProductIds(
            visibleCategoryIds, PageRequest.of(0, maxItems));
    List<Long> targetProductIds = new ArrayList<>();
    for (Object[] row : bestSellingIds) {
      targetProductIds.add((Long) row[0]);
    }

    if (targetProductIds.size() < maxItems) {
      List<Product> latest =
          productRepository.findByStatusAndCategory_CategoryIdInOrderByCreatedAtDesc(
              "ACTIVE", visibleCategoryIds, PageRequest.of(0, maxItems));
      for (Product p : latest) {
        if (!targetProductIds.contains(p.getProductId())) {
          targetProductIds.add(p.getProductId());
        }
        if (targetProductIds.size() >= maxItems) break;
      }
    }

    List<Product> products =
        productRepository.findAllById(targetProductIds).stream()
            .filter(CategoryVisibilityHelper::isProductEffectivelyVisible)
            .toList();

    List<ProductFeaturedResponse> result = new ArrayList<>();
    LocalDateTime now = LocalDateTime.now();

    List<Long> activeProductIds = products.stream().map(Product::getProductId).toList();
    List<ProductVariant> allVariants =
        activeProductIds.isEmpty()
            ? List.of()
            : productVariantRepository.findByProduct_ProductIdInAndStatus(
                activeProductIds, "ACTIVE");
    Map<Long, List<ProductVariant>> variantsByProduct =
        allVariants.stream().collect(Collectors.groupingBy(v -> v.getProduct().getProductId()));

    List<Long> allVariantIds =
        allVariants.stream().map(ProductVariant::getVariantId).distinct().toList();

    Map<Long, List<PromotionVariant>> promosByVariant =
        allVariantIds.isEmpty()
            ? Map.of()
            : promotionVariantRepository
                .findActivePromotionsForVariantIds(allVariantIds, now)
                .stream()
                .collect(Collectors.groupingBy(pv -> pv.getVariant().getVariantId()));

    Map<Long, Inventory> inventoryMap =
        allVariantIds.isEmpty()
            ? Map.of()
            : inventoryRepository.findByVariant_VariantIdIn(allVariantIds).stream()
                .collect(Collectors.toMap(i -> i.getVariant().getVariantId(), i -> i, (a, b) -> a));
    Map<Long, ProductRatingStat> ratingMap = getRatingStatsMap(activeProductIds);

    for (Product product : products) {
      List<ProductVariant> variants =
          variantsByProduct.getOrDefault(product.getProductId(), List.of());
      if (variants.isEmpty()) continue;

      PromotionVariant bestPromo =
          variants.stream()
              .flatMap(v -> promosByVariant.getOrDefault(v.getVariantId(), List.of()).stream())
              .filter(pv -> pv.getPromotionalPrice() != null)
              .min(Comparator.comparing(PromotionVariant::getPromotionalPrice))
              .orElse(null);

      ProductVariant displayVariant =
          bestPromo != null && bestPromo.getVariant() != null
              ? bestPromo.getVariant()
              : variants.get(0);
      BigDecimal originalPrice =
          displayVariant.getCompareAtPrice() != null
                  && displayVariant.getCompareAtPrice().compareTo(BigDecimal.ZERO) > 0
              ? displayVariant.getCompareAtPrice()
              : (displayVariant.getPrice() != null
                  ? displayVariant.getPrice()
                  : product.getBasePrice());
      BigDecimal salePrice =
          bestPromo != null
              ? bestPromo.getPromotionalPrice()
              : (displayVariant.getPrice() != null ? displayVariant.getPrice() : originalPrice);
      int discountPercent = 0;
      ProductFeaturedResponse.PromotionSummary promoSummary = null;

      if (originalPrice != null
          && originalPrice.compareTo(BigDecimal.ZERO) > 0
          && salePrice != null
          && salePrice.compareTo(originalPrice) < 0) {
        discountPercent =
            originalPrice
                .subtract(salePrice)
                .multiply(BigDecimal.valueOf(100))
                .divide(originalPrice, 0, RoundingMode.HALF_UP)
                .intValue();
      }
      if (bestPromo != null && bestPromo.getPromotion() != null) {
        Promotion p = bestPromo.getPromotion();
        promoSummary =
            ProductFeaturedResponse.PromotionSummary.builder()
                .promotionId(p.getPromotionId())
                .name(p.getPromotionName())
                .endAt(DateTimeUtil.formatIsoInstant(p.getEndDate()))
                .build();
      }

      boolean inStock =
          variants.stream()
              .anyMatch(
                  v -> {
                    Inventory inv = inventoryMap.get(v.getVariantId());
                    return inv != null && inv.getAvailableQty() > 0;
                  });

      result.add(
          ProductFeaturedResponse.builder()
              .productId(product.getProductId())
              .name(product.getProductName())
              .primaryImage(product.getThumbnailUrl())
              .originalPrice(originalPrice)
              .salePrice(salePrice)
              .discountPercent(Math.max(0, discountPercent))
              .rating(
                  ratingMap
                      .getOrDefault(product.getProductId(), new ProductRatingStat(0.0, 0))
                      .rating())
              .reviewCount(
                  ratingMap
                      .getOrDefault(product.getProductId(), new ProductRatingStat(0.0, 0))
                      .reviewCount())
              .promotion(promoSummary)
              .inStock(inStock)
              .build());
    }

    return result;
  }

  // =========================================================================
  // 4.3 GET /api/v1/products/{id} - Chi tiết sản phẩm
  // =========================================================================
  @Transactional(readOnly = true)
  public ProductDetailResponse getProductDetail(Long id) {
    Product product =
        productRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND, "Không tìm thấy sản phẩm có ID " + id + "!"));

    if (!CategoryVisibilityHelper.isProductEffectivelyVisible(product)) {
      throw new AppException(
          ErrorCode.PRODUCT_NOT_FOUND, "Không tìm thấy sản phẩm có ID " + id + "!");
    }

    // Images
    List<ProductImage> images =
        productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(id);
    List<ProductDetailResponse.ProductImageResponse> imageResponses =
        images.stream()
            .map(
                img ->
                    ProductDetailResponse.ProductImageResponse.builder()
                        .imageId(img.getImageId())
                        .imageUrl(img.getImageUrl())
                        .isPrimary(Boolean.TRUE.equals(img.getIsPrimary()))
                        .sortOrder(img.getSortOrder())
                        .build())
            .toList();

    // Specs grouped
    List<ProductSpec> specs = productSpecRepository.findByProduct_ProductIdOrderBySortOrderAsc(id);
    Map<String, List<ProductSpec>> grouped = new LinkedHashMap<>();
    for (ProductSpec spec : specs) {
      String group =
          (spec.getGroupName() != null && !spec.getGroupName().isBlank())
              ? spec.getGroupName().trim()
              : "Thông số chung";
      grouped.computeIfAbsent(group, k -> new ArrayList<>()).add(spec);
    }

    List<ProductDetailResponse.SpecGroupResponse> specGroupResponses = new ArrayList<>();
    for (Map.Entry<String, List<ProductSpec>> entry : grouped.entrySet()) {
      List<ProductDetailResponse.SpecItemResponse> items =
          entry.getValue().stream()
              .map(
                  s ->
                      ProductDetailResponse.SpecItemResponse.builder()
                          .specName(s.getSpecName())
                          .specValue(s.getSpecValue())
                          .build())
              .toList();
      specGroupResponses.add(
          ProductDetailResponse.SpecGroupResponse.builder()
              .groupName(entry.getKey())
              .items(items)
              .build());
    }

    // Variants
    List<ProductVariant> variants = productVariantRepository.findByProduct_ProductId(id);
    List<Long> variantIds = variants.stream().map(ProductVariant::getVariantId).toList();
    List<Inventory> inventories =
        variantIds.isEmpty()
            ? Collections.emptyList()
            : inventoryRepository.findByVariant_VariantIdIn(variantIds);
    Map<Long, Inventory> invMap =
        inventories.stream()
            .collect(
                Collectors.toMap(inv -> inv.getVariant().getVariantId(), inv -> inv, (a, b) -> a));

    Map<Long, BigDecimal> promoPriceByVariantId =
        variantIds.isEmpty()
            ? Map.of()
            : promotionVariantRepository
                .findActivePromotionsForVariantIds(variantIds, LocalDateTime.now())
                .stream()
                .filter(pv -> pv.getVariant() != null && pv.getPromotionalPrice() != null)
                .collect(
                    Collectors.toMap(
                        pv -> pv.getVariant().getVariantId(),
                        PromotionVariant::getPromotionalPrice,
                        BigDecimal::min));

    List<ProductDetailResponse.VariantDetailResponse> variantResponses =
        variants.stream()
            .map(
                v -> {
                  ProductDetailResponse.VariantDetailResponse dto =
                      productVariantMapper.toVariantDetailResponse(v, invMap.get(v.getVariantId()));
                  BigDecimal promoPrice = promoPriceByVariantId.get(v.getVariantId());
                  if (promoPrice != null) {
                    dto.setSalePrice(promoPrice);
                    dto.setPrice(promoPrice);
                  }
                  return dto;
                })
            .toList();

    ProductRatingStat ratingStat =
        getRatingStatsMap(List.of(id)).getOrDefault(id, new ProductRatingStat(0.0, 0));

    return ProductDetailResponse.builder()
        .productId(product.getProductId())
        .name(product.getProductName())
        .brand(
            product.getBrand() != null
                ? ProductSummaryResponse.BrandSummary.builder()
                    .brandId(product.getBrand().getBrandId())
                    .name(product.getBrand().getBrandName())
                    .build()
                : null)
        .category(toCategorySummary(product.getCategory()))
        .description(product.getDescription())
        .warrantyPolicy(product.getWarrantyPolicy())
        .status(product.getStatus())
        .soldCount(getSoldCountMap(List.of(id)).getOrDefault(id, 0))
        .rating(ratingStat.rating())
        .reviewCount(ratingStat.reviewCount())
        .images(imageResponses)
        .specs(specGroupResponses)
        .variantSchema(resolveEffectiveVariantSchema(product.getCategory()))
        .variants(variantResponses)
        .build();
  }

  // =========================================================================
  // 4.3C GET /api/v1/products/compare - So sánh sản phẩm cùng danh mục cha
  // =========================================================================
  @Transactional(readOnly = true)
  public ProductCompareResponse compareProducts(List<Long> productIds) {
    if (productIds == null || productIds.isEmpty()) {
      return ProductCompareResponse.builder()
          .products(Collections.emptyList())
          .build();
    }

    if (productIds.size() > 3) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Chỉ được so sánh tối đa 3 sản phẩm cùng lúc!");
    }

    List<Long> uniqueIds = productIds.stream().distinct().toList();
    List<ProductDetailResponse> detailList = new ArrayList<>();
    Category rootCategory = null;

    for (Long id : uniqueIds) {
      ProductDetailResponse detail = getProductDetail(id);
      Product product = productRepository.findById(id).orElse(null);
      Category prodCat = product != null ? product.getCategory() : null;
      Category prodRoot = getRootCategory(prodCat);

      if (prodRoot != null && (prodRoot.getCategoryId() == 4L || (prodRoot.getCategoryName() != null && prodRoot.getCategoryName().toLowerCase().contains("phụ kiện")))) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Tính năng so sánh không áp dụng cho ngành hàng Phụ kiện di động & Âm thanh!");
      }

      if (rootCategory == null) {
        rootCategory = prodRoot;
      } else {
        Long expectedRootId = rootCategory != null ? rootCategory.getCategoryId() : null;
        Long actualRootId = prodRoot != null ? prodRoot.getCategoryId() : null;
        if (!Objects.equals(expectedRootId, actualRootId)) {
          String rootName = rootCategory != null ? rootCategory.getCategoryName() : "Không xác định";
          String actualName = prodRoot != null ? prodRoot.getCategoryName() : "Không xác định";
          throw new AppException(
              ErrorCode.INVALID_REQUEST,
              String.format(
                  "Không thể so sánh các sản phẩm khác danh mục cha! Sản phẩm '%s' thuộc nhóm '%s', trong khi sản phẩm trước đó thuộc nhóm '%s'.",
                  detail.getName(),
                  actualName,
                  rootName));
        }
      }

      detailList.add(detail);
    }

    ProductSummaryResponse.CategorySummary rootCategorySummary = toCategorySummary(rootCategory);
    if (rootCategorySummary != null) {
      rootCategorySummary.setVariantSchema(resolveEffectiveVariantSchema(rootCategory));
    }

    return ProductCompareResponse.builder()
        .rootCategory(rootCategorySummary)
        .products(detailList)
        .build();
  }

  public Category getRootCategory(Category category) {
    if (category == null) return null;
    Category current = category;
    int depth = 0;
    while (current.getParent() != null && depth < 10) {
      current = current.getParent();
      depth++;
    }
    return current;
  }

  public ProductSummaryResponse.CategorySummary toCategorySummary(Category cat) {
    if (cat == null) return null;
    Category root = getRootCategory(cat);
    return ProductSummaryResponse.CategorySummary.builder()
        .categoryId(cat.getCategoryId())
        .name(cat.getCategoryName())
        .parentId(cat.getParent() != null ? cat.getParent().getCategoryId() : null)
        .parentName(cat.getParent() != null ? cat.getParent().getCategoryName() : null)
        .rootCategoryId(root != null ? root.getCategoryId() : cat.getCategoryId())
        .rootCategoryName(root != null ? root.getCategoryName() : cat.getCategoryName())
        .isVisible(cat.getIsActive())
        .effectiveVisible(CategoryVisibilityHelper.isCategoryTreeVisible(cat))
        .build();
  }

  // =========================================================================
  // 4.3B GET /api/v1/admin/products/{id} - Chi tiết sản phẩm đầy đủ cho Admin (bất kể trạng thái)
  // =========================================================================
  @Transactional(readOnly = true)
  public AdminProductDetailResponse getAdminProductDetail(Long id) {
    securityHelper.authenticateStaffOrAdmin();
    Product product =
        productRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND, "Không tìm thấy sản phẩm có ID " + id + "!"));

    List<VariantSchemaField> effectiveSchema = resolveEffectiveVariantSchema(product.getCategory());

    List<ProductImage> images =
        productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(id);
    List<ProductSpec> specs = productSpecRepository.findByProduct_ProductIdOrderBySortOrderAsc(id);
    List<ProductVariant> variants = productVariantRepository.findByProduct_ProductId(id);

    List<Long> varIds = variants.stream().map(ProductVariant::getVariantId).toList();
    Map<Long, Inventory> inventoryMap =
        varIds.isEmpty()
            ? Map.of()
            : inventoryRepository.findByVariant_VariantIdIn(varIds).stream()
                .filter(i -> i.getVariant() != null)
                .collect(Collectors.toMap(i -> i.getVariant().getVariantId(), i -> i, (a, b) -> a));
    Set<Long> variantIdsWithHistory = new HashSet<>();
    if (!varIds.isEmpty()) {
      variantIdsWithHistory.addAll(orderItemRepository.findVariantIdsHavingItems(varIds));
      variantIdsWithHistory.addAll(
          inventoryTransactionRepository.findVariantIdsHavingTransactions(varIds));
    }

    List<AdminProductDetailResponse.AdminProductImageResponse> imageResponses =
        images.stream()
            .map(
                img -> {
                  String url = img.getImageUrl() != null ? img.getImageUrl() : "";
                  String objectKey = img.getObjectKey();
                  String bucket = img.getBucket();
                  if (objectKey == null || objectKey.isBlank()) {
                    objectKey = url;
                    if (url.contains("/products/")) {
                      objectKey = url.substring(url.indexOf("/products/") + "/products/".length());
                      if (objectKey.contains("?")) {
                        objectKey = objectKey.substring(0, objectKey.indexOf("?"));
                      }
                    }
                  }
                  if (bucket == null || bucket.isBlank()) {
                    bucket = "products";
                  }
                  return AdminProductDetailResponse.AdminProductImageResponse.builder()
                      .imageId(img.getImageId())
                      .imageUrl(url)
                      .objectKey(objectKey)
                      .bucket(bucket)
                      .isPrimary(Boolean.TRUE.equals(img.getIsPrimary()))
                      .sortOrder(img.getSortOrder())
                      .build();
                })
            .toList();

    List<AdminProductDetailResponse.AdminProductSpecResponse> specResponses =
        specs.stream()
            .map(
                s ->
                    AdminProductDetailResponse.AdminProductSpecResponse.builder()
                        .specId(s.getSpecId())
                        .groupName(s.getGroupName())
                        .specName(s.getSpecName())
                        .specValue(s.getSpecValue())
                        .sortOrder(s.getSortOrder())
                        .build())
            .toList();

    List<AdminProductDetailResponse.AdminProductVariantResponse> variantResponses =
        variants.stream()
            .map(
                v -> {
                  Inventory inv = inventoryMap.get(v.getVariantId());
                  boolean hasTx = variantIdsWithHistory.contains(v.getVariantId());

                  AdminProductDetailResponse.AdminVariantInventoryResponse invResp = null;
                  if (inv != null) {
                    invResp =
                        AdminProductDetailResponse.AdminVariantInventoryResponse.builder()
                            .inventoryId(inv.getInventoryId())
                            .onHandQty(inv.getOnHandQty())
                            .reservedQty(inv.getReservedQty())
                            .availableQty(inv.getAvailableQty())
                            .minThreshold(inv.getMinThreshold() != null ? inv.getMinThreshold() : 5)
                            .build();
                  }

                  BigDecimal curPrice = v.getPrice();
                  BigDecimal origPrice =
                      v.getCompareAtPrice() != null
                              && v.getCompareAtPrice().compareTo(BigDecimal.ZERO) > 0
                          ? v.getCompareAtPrice()
                          : curPrice;

                  return AdminProductDetailResponse.AdminProductVariantResponse.builder()
                      .variantId(v.getVariantId())
                      .sku(v.getSku())
                      .variantName(
                          v.getVariantName() != null
                              ? v.getVariantName()
                              : ProductVariantHelper.buildVariantNameFromSchema(
                                  product.getProductName(), v, effectiveSchema))
                      .color(v.getColor())
                      .ramGb(v.getRamGb())
                      .romGb(v.getRomGb())
                      .connectionType(v.getConnectionType())
                      .attributes(v.getAttributes())
                      .listPrice(origPrice)
                      .salePrice(curPrice)
                      .compareAtPrice(origPrice)
                      .price(curPrice)
                      .imageUrl(v.getImageUrl())
                      .isActive("ACTIVE".equalsIgnoreCase(v.getStatus()))
                      .hasTransactions(hasTx)
                      .inventory(invResp)
                      .build();
                })
            .toList();

    return AdminProductDetailResponse.builder()
        .productId(product.getProductId())
        .name(product.getProductName())
        .categoryId(product.getCategory() != null ? product.getCategory().getCategoryId() : null)
        .categoryName(
            product.getCategory() != null ? product.getCategory().getCategoryName() : null)
        .categoryEffectiveVisible(
            CategoryVisibilityHelper.isCategoryTreeVisible(product.getCategory()))
        .brandId(product.getBrand() != null ? product.getBrand().getBrandId() : null)
        .brandName(product.getBrand() != null ? product.getBrand().getBrandName() : null)
        .description(product.getDescription())
        .warrantyPolicy(product.getWarrantyPolicy())
        .status(product.getStatus())
        .effectiveVariantSchema(effectiveSchema)
        .images(imageResponses)
        .specs(specResponses)
        .variants(variantResponses)
        .build();
  }

  // =========================================================================
  // 4.4 GET /api/v1/products/{id}/related - Sản phẩm liên quan
  // =========================================================================
  @Transactional(readOnly = true)
  public List<ProductRelatedResponse> getRelatedProducts(Long id, int limit) {
    Product current =
        productRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND, "Không tìm thấy sản phẩm có ID " + id + "!"));

    if (!CategoryVisibilityHelper.isProductEffectivelyVisible(current)) {
      return Collections.emptyList();
    }

    int maxItems = limit > 0 ? limit : 4;
    Category cat = current.getCategory();
    if (cat == null) {
      return Collections.emptyList();
    }

    Set<Long> visibleCategoryIds =
        CategoryVisibilityHelper.resolveVisibleCategoryIds(categoryRepository.findAll());
    if (visibleCategoryIds.isEmpty()) {
      return Collections.emptyList();
    }

    Long subCategoryId = null;
    Long parentCategoryId = null;

    if (cat.getParent() != null) {
      subCategoryId = cat.getCategoryId();
      parentCategoryId = cat.getParent().getCategoryId();
    } else {
      parentCategoryId = cat.getCategoryId();
    }

    List<Product> related =
        productRepository.findRelatedProducts(
            id, subCategoryId, parentCategoryId, visibleCategoryIds, PageRequest.of(0, maxItems));
    if (related.isEmpty()) {
      return Collections.emptyList();
    }

    List<Long> relIds = related.stream().map(Product::getProductId).toList();
    List<ProductVariant> variants =
        productVariantRepository.findByProduct_ProductIdInAndStatus(relIds, "ACTIVE");
    Map<Long, List<ProductVariant>> variantsByProduct =
        variants.stream().collect(Collectors.groupingBy(v -> v.getProduct().getProductId()));

    List<ProductImage> images =
        productImageRepository.findByProduct_ProductIdInAndIsPrimaryTrue(relIds);
    Map<Long, String> primaryImageByProduct =
        images.stream()
            .collect(
                Collectors.toMap(
                    img -> img.getProduct().getProductId(),
                    ProductImage::getImageUrl,
                    (a, b) -> a));

    List<ProductRelatedResponse> response = new ArrayList<>();
    Map<Long, ProductRatingStat> ratingMap = getRatingStatsMap(relIds);
    for (Product p : related) {
      List<ProductVariant> pVars =
          variantsByProduct.getOrDefault(p.getProductId(), Collections.emptyList());
      BigDecimal minP =
          pVars.stream()
              .map(ProductVariant::getPrice)
              .filter(Objects::nonNull)
              .min(BigDecimal::compareTo)
              .orElse(p.getBasePrice());

      String img = primaryImageByProduct.getOrDefault(p.getProductId(), p.getThumbnailUrl());

      response.add(
          ProductRelatedResponse.builder()
              .productId(p.getProductId())
              .name(p.getProductName())
              .primaryImage(img)
              .minPrice(minP)
              .rating(
                  ratingMap
                      .getOrDefault(p.getProductId(), new ProductRatingStat(0.0, 0))
                      .rating())
              .reviewCount(
                  ratingMap
                      .getOrDefault(p.getProductId(), new ProductRatingStat(0.0, 0))
                      .reviewCount())
              .brand(p.getBrand() != null ? p.getBrand().getBrandName() : null)
              .build());
    }

    return response;
  }

  // =========================================================================
  // 4.5 POST /api/v1/admin/products - Tạo mới sản phẩm trọn gói
  // =========================================================================
  @Transactional(rollbackFor = Exception.class)
  public CreateProductResponse createProduct(CreateProductRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    Category category =
        categoryRepository
            .findById(request.getCategoryId())
            .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

    Brand brand =
        brandRepository
            .findById(request.getBrandId())
            .orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));

    // Validate duplicates and positive prices/initial stock within request and database
    Set<String> skuSet = new HashSet<>();
    for (CreateProductRequest.VariantItemRequest v : request.getVariants()) {
      String sku = v.getSku().trim();
      if (!skuSet.add(sku)) {
        throw new AppException(
            ErrorCode.DUPLICATE_SKU, "Mã SKU '" + sku + "' bị trùng lặp trong yêu cầu!");
      }
      if (productVariantRepository.existsBySku(sku)) {
        throw new AppException(
            ErrorCode.DUPLICATE_SKU, "Mã SKU '" + sku + "' đã tồn tại trong hệ thống!");
      }
      if (v.getListPrice() == null || v.getListPrice().compareTo(BigDecimal.ZERO) <= 0) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Biến thể '" + sku + "': Giá niêm yết (listPrice) phải lớn hơn 0!");
      }
      if (v.getSalePrice() == null || v.getSalePrice().compareTo(BigDecimal.ZERO) <= 0) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Biến thể '" + sku + "': Giá bán (salePrice) phải lớn hơn 0!");
      }
      if (v.getSalePrice().compareTo(v.getListPrice()) > 0) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Biến thể '"
                + sku
                + "': Giá bán (salePrice) không được lớn hơn giá niêm yết (listPrice)!");
      }
      if (v.getInitialOnHandQty() == null || v.getInitialOnHandQty() <= 0) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST,
            "Biến thể '" + sku + "': Số lượng tồn ban đầu (initialOnHandQty) phải lớn hơn 0!");
      }
    }

    // Determine base price and primary image
    BigDecimal minPrice =
        request.getVariants().stream()
            .map(CreateProductRequest.VariantItemRequest::getSalePrice)
            .filter(Objects::nonNull)
            .min(BigDecimal::compareTo)
            .orElse(BigDecimal.ZERO);

    List<ResolvedImageData> resolvedImages = new ArrayList<>();
    List<String> consumedUploadIds = new ArrayList<>();
    if (request.getImages() != null && !request.getImages().isEmpty()) {
      int order = 1;
      for (CreateProductRequest.ImageItemRequest img : request.getImages()) {
        int sortOrder = img.getSortOrder() != null ? img.getSortOrder() : order++;
        boolean isPrimary = Boolean.TRUE.equals(img.getIsPrimary());
        if (img.getUploadId() != null && !img.getUploadId().isBlank()) {
          String uploadId = img.getUploadId().trim();
          UploadSessionData session = validateCompletedUploadSession(uploadId, null);
          String resolvedUrl =
              minioStorageService.getFileUrl(session.getBucket(), session.getObjectKey());
          resolvedImages.add(
              new ResolvedImageData(
                  resolvedUrl,
                  session.getBucket(),
                  session.getObjectKey(),
                  session.getOriginalFileName(),
                  session.getContentType(),
                  session.getActualSize() != null
                      ? session.getActualSize()
                      : session.getExpectedSize(),
                  session.getEtag(),
                  isPrimary,
                  sortOrder));
          consumedUploadIds.add(uploadId);
        } else {
          ProductVariantHelper.validateImageUrlNotBase64(img.getImageUrl());
          resolvedImages.add(
              new ResolvedImageData(
                  img.getImageUrl(), null, null, null, null, null, null, isPrimary, sortOrder));
        }
      }
    }

    String primaryImageUrl = null;
    if (!resolvedImages.isEmpty()) {
      primaryImageUrl =
          resolvedImages.stream()
              .filter(ResolvedImageData::isPrimary)
              .map(ResolvedImageData::imageUrl)
              .findFirst()
              .orElse(resolvedImages.get(0).imageUrl());
    }

    String baseSlug = CategoriesAndBrandsService.toSlug(request.getName());
    String slug = generateUniqueSlug(baseSlug, null);

    String status =
        (request.getStatus() != null && !request.getStatus().isBlank())
            ? request.getStatus().toUpperCase()
            : "ACTIVE";

    Product product =
        Product.builder()
            .productName(request.getName().trim())
            .category(category)
            .brand(brand)
            .description(request.getDescription())
            .warrantyPolicy(request.getWarrantyPolicy())
            .basePrice(minPrice)
            .thumbnailUrl(primaryImageUrl)
            .slug(slug)
            .status(status)
            .build();

    Product savedProduct = productRepository.save(product);

    // Images
    int totalImages = 0;
    for (ResolvedImageData img : resolvedImages) {
      ProductImage image =
          ProductImage.builder()
              .product(savedProduct)
              .imageUrl(img.imageUrl())
              .bucket(img.bucket())
              .objectKey(img.objectKey())
              .originalFileName(img.originalFileName())
              .contentType(img.contentType())
              .fileSize(img.fileSize())
              .etag(img.etag())
              .isPrimary(img.isPrimary())
              .displayOrder(img.sortOrder())
              .build();
      productImageRepository.save(image);
      totalImages++;
    }

    if (!consumedUploadIds.isEmpty()) {
      List<String> idsToDelete = List.copyOf(consumedUploadIds);
      runAfterCommit(() -> idsToDelete.forEach(tokenRedisService::deleteUploadSession));
    }

    // Specs
    int totalSpecs = 0;
    if (request.getSpecs() != null) {
      int order = 1;
      for (CreateProductRequest.SpecItemRequest specReq : request.getSpecs()) {
        ProductSpec spec =
            ProductSpec.builder()
                .product(savedProduct)
                .groupName(specReq.getGroupName())
                .specName(specReq.getSpecName())
                .specValue(specReq.getSpecValue())
                .sortOrder(specReq.getSortOrder() != null ? specReq.getSortOrder() : order++)
                .build();
        productSpecRepository.save(spec);
        totalSpecs++;
      }
    }

    // Variants & Inventories
    List<VariantSchemaField> schema = resolveEffectiveVariantSchema(category);
    List<ProductVariant> createdVariantsList = new ArrayList<>();
    List<CreateProductResponse.CreatedVariantSummary> createdVariants = new ArrayList<>();
    for (CreateProductRequest.VariantItemRequest vReq : request.getVariants()) {
      Map<String, Object> sanitizedAttrs =
          ProductVariantHelper.validateAndSanitizeVariant(
              vReq.getSku(),
              vReq.getColor(),
              vReq.getRamGb(),
              vReq.getRomGb(),
              vReq.getConnectionType(),
              vReq.getAttributes(),
              schema);

      ProductVariantHelper.checkDuplicateVariantCombination(
          savedProduct.getProductId(),
          vReq.getColor(),
          vReq.getRamGb(),
          vReq.getRomGb(),
          vReq.getConnectionType(),
          sanitizedAttrs,
          createdVariantsList);

      String variantImageUrl = primaryImageUrl;
      if (vReq.getImageUrl() != null && !vReq.getImageUrl().isBlank()) {
        ProductVariantHelper.validateImageUrlNotBase64(vReq.getImageUrl());
        variantImageUrl = vReq.getImageUrl().trim();
      }

      ProductVariant variant =
          ProductVariant.builder()
              .product(savedProduct)
              .sku(vReq.getSku().trim())
              .price(vReq.getSalePrice())
              .compareAtPrice(vReq.getListPrice())
              .color(vReq.getColor())
              .ramGb(vReq.getRamGb())
              .romGb(vReq.getRomGb())
              .connectionType(vReq.getConnectionType())
              .attributes(sanitizedAttrs)
              .status("ACTIVE")
              .imageUrl(variantImageUrl)
              .build();

      String variantName =
          ProductVariantHelper.buildVariantNameFromSchema(
              savedProduct.getProductName(), variant, schema);
      variant.setVariantName(variantName);

      ProductVariant savedVariant = productVariantRepository.save(variant);
      createdVariantsList.add(savedVariant);

      int onHand = vReq.getInitialOnHandQty() != null ? vReq.getInitialOnHandQty() : 0;
      int threshold = vReq.getMinThreshold() != null ? vReq.getMinThreshold() : 5;

      Inventory inventory =
          Inventory.builder()
              .variant(savedVariant)
              .quantity(onHand)
              .reservedQuantity(0)
              .minThreshold(threshold)
              .build();

      Inventory savedInventory = inventoryRepository.save(inventory);

      createdVariants.add(
          CreateProductResponse.CreatedVariantSummary.builder()
              .variantId(savedVariant.getVariantId())
              .sku(savedVariant.getSku())
              .listPrice(resolveVariantListPrice(savedVariant))
              .salePrice(savedVariant.getPrice())
              .inventory(
                  CreateProductResponse.InventorySummary.builder()
                      .inventoryId(savedInventory.getInventoryId())
                      .onHandQty(savedInventory.getOnHandQty())
                      .reservedQty(savedInventory.getReservedQty())
                      .availableQty(savedInventory.getAvailableQty())
                      .minThreshold(savedInventory.getMinThreshold())
                      .build())
              .build());
    }

    // Audit Log
    try {
      auditLogRepository.log(
          operator,
          "CREATE_PRODUCT",
          "Product",
          savedProduct.getProductId(),
          null,
          savedProduct.getProductName());
    } catch (Exception e) {
      log.warn("Không thể ghi audit log cho createProduct: {}", e.getMessage());
    }

    return CreateProductResponse.builder()
        .productId(savedProduct.getProductId())
        .name(savedProduct.getProductName())
        .categoryId(savedProduct.getCategory().getCategoryId())
        .brandId(savedProduct.getBrand().getBrandId())
        .status(savedProduct.getStatus())
        .totalImages(totalImages)
        .totalSpecs(totalSpecs)
        .createdVariants(createdVariants)
        .createdAt(
            savedProduct.getCreatedAt() != null
                ? savedProduct.getCreatedAt().toString()
                : LocalDateTime.now().toString())
        .build();
  }

  // =========================================================================
  // 4.6 PUT /api/v1/admin/products/{id} - Cập nhật thông tin sản phẩm & Specs
  // =========================================================================
  @Transactional(rollbackFor = Exception.class)
  public UpdateProductResponse updateProduct(Long id, UpdateProductRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    Product product =
        productRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND, "Không tìm thấy sản phẩm có ID " + id + "!"));

    String oldName = product.getProductName();

    if (request.getName() != null && !request.getName().isBlank()) {
      product.setProductName(request.getName().trim());
      String baseSlug = CategoriesAndBrandsService.toSlug(request.getName());
      product.setSlug(generateUniqueSlug(baseSlug, product.getProductId()));
    }

    if (request.getCategoryId() != null) {
      Category category =
          categoryRepository
              .findById(request.getCategoryId())
              .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
      product.setCategory(category);
    }

    if (request.getBrandId() != null) {
      Brand brand =
          brandRepository
              .findById(request.getBrandId())
              .orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));
      product.setBrand(brand);
    }

    if (request.getDescription() != null) {
      product.setDescription(request.getDescription());
    }

    if (request.getWarrantyPolicy() != null) {
      product.setWarrantyPolicy(request.getWarrantyPolicy());
    }

    // Update images if provided
    if (request.getImages() != null) {
      List<ProductImage> existingImages =
          productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(id);
      Map<Long, ProductImage> existingById =
          existingImages.stream()
              .filter(img -> img.getImageId() != null)
              .collect(Collectors.toMap(ProductImage::getImageId, img -> img, (a, b) -> a));
      Map<String, ProductImage> existingByUrl =
          existingImages.stream()
              .filter(img -> img.getImageUrl() != null && !img.getImageUrl().isBlank())
              .collect(Collectors.toMap(ProductImage::getImageUrl, img -> img, (a, b) -> a));

      List<ResolvedImageData> resolvedImages = new ArrayList<>();
      List<String> consumedUploadIds = new ArrayList<>();
      int order = 1;
      for (UpdateProductRequest.UpdateImageItem imgReq : request.getImages()) {
        int sortOrder = imgReq.getSortOrder() != null ? imgReq.getSortOrder() : order++;
        boolean isPrimary = Boolean.TRUE.equals(imgReq.getIsPrimary());
        if (imgReq.getUploadId() != null && !imgReq.getUploadId().isBlank()) {
          String uploadId = imgReq.getUploadId().trim();
          UploadSessionData session = validateCompletedUploadSession(uploadId, id);
          String resolvedUrl =
              minioStorageService.getFileUrl(session.getBucket(), session.getObjectKey());
          resolvedImages.add(
              new ResolvedImageData(
                  resolvedUrl,
                  session.getBucket(),
                  session.getObjectKey(),
                  session.getOriginalFileName(),
                  session.getContentType(),
                  session.getActualSize() != null
                      ? session.getActualSize()
                      : session.getExpectedSize(),
                  session.getEtag(),
                  isPrimary,
                  sortOrder));
          consumedUploadIds.add(uploadId);
        } else {
          ProductVariantHelper.validateImageUrlNotBase64(imgReq.getImageUrl());
          ProductImage matched =
              imgReq.getImageId() != null
                  ? existingById.get(imgReq.getImageId())
                  : (imgReq.getImageUrl() != null ? existingByUrl.get(imgReq.getImageUrl()) : null);
          String resolvedUrl =
              (imgReq.getImageUrl() != null && !imgReq.getImageUrl().isBlank())
                  ? imgReq.getImageUrl()
                  : (matched != null ? matched.getImageUrl() : null);
          ProductVariantHelper.validateImageUrlNotBase64(resolvedUrl);
          resolvedImages.add(
              new ResolvedImageData(
                  resolvedUrl,
                  matched != null ? matched.getBucket() : null,
                  matched != null ? matched.getObjectKey() : null,
                  matched != null ? matched.getOriginalFileName() : null,
                  matched != null ? matched.getContentType() : null,
                  matched != null ? matched.getFileSize() : null,
                  matched != null ? matched.getEtag() : null,
                  isPrimary,
                  sortOrder));
        }
      }

      Set<String> retainedKeys =
          resolvedImages.stream()
              .filter(r -> r.objectKey() != null && !r.objectKey().isBlank())
              .map(r -> (r.bucket() != null ? r.bucket() : "products") + "/" + r.objectKey())
              .collect(Collectors.toSet());

      List<MinioObjectRef> removedObjects =
          existingImages.stream()
              .filter(old -> old.getObjectKey() != null && !old.getObjectKey().isBlank())
              .filter(
                  old -> {
                    String b =
                        old.getBucket() != null && !old.getBucket().isBlank()
                            ? old.getBucket()
                            : "products";
                    return !retainedKeys.contains(b + "/" + old.getObjectKey());
                  })
              .map(
                  old ->
                      new MinioObjectRef(
                          old.getBucket() != null && !old.getBucket().isBlank()
                              ? old.getBucket()
                              : "products",
                          old.getObjectKey()))
              .toList();

      productImageRepository.deleteByProduct_ProductId(id);
      String newPrimaryUrl = null;
      for (ResolvedImageData resolved : resolvedImages) {
        ProductImage img =
            ProductImage.builder()
                .product(product)
                .imageUrl(resolved.imageUrl())
                .bucket(resolved.bucket())
                .objectKey(resolved.objectKey())
                .originalFileName(resolved.originalFileName())
                .contentType(resolved.contentType())
                .fileSize(resolved.fileSize())
                .etag(resolved.etag())
                .isPrimary(resolved.isPrimary())
                .displayOrder(resolved.sortOrder())
                .build();
        productImageRepository.save(img);
        if (resolved.isPrimary() && newPrimaryUrl == null) {
          newPrimaryUrl = resolved.imageUrl();
        }
      }
      if (newPrimaryUrl != null) {
        product.setThumbnailUrl(newPrimaryUrl);
      } else if (!resolvedImages.isEmpty()) {
        product.setThumbnailUrl(resolvedImages.get(0).imageUrl());
      } else {
        product.setThumbnailUrl(null);
      }

      if (!consumedUploadIds.isEmpty() || !removedObjects.isEmpty()) {
        List<String> idsToDelete = List.copyOf(consumedUploadIds);
        List<MinioObjectRef> objectsToDelete = List.copyOf(removedObjects);
        runAfterCommit(
            () -> {
              idsToDelete.forEach(tokenRedisService::deleteUploadSession);
              objectsToDelete.forEach(
                  obj -> minioStorageService.deleteObject(obj.bucket(), obj.objectKey()));
            });
      }
    }

    // Update specs if provided
    if (request.getSpecs() != null) {
      productSpecRepository.deleteByProduct_ProductId(id);
      int order = 1;
      for (UpdateProductRequest.UpdateSpecItem specReq : request.getSpecs()) {
        ProductSpec spec =
            ProductSpec.builder()
                .product(product)
                .groupName(specReq.getGroupName())
                .specName(specReq.getSpecName())
                .specValue(specReq.getSpecValue())
                .sortOrder(specReq.getSortOrder() != null ? specReq.getSortOrder() : order++)
                .build();
        productSpecRepository.save(spec);
      }
    }

    Product saved = productRepository.save(product);

    // Audit Log
    try {
      auditLogRepository.log(
          operator,
          "UPDATE_PRODUCT",
          "Product",
          saved.getProductId(),
          oldName,
          saved.getProductName());
    } catch (Exception e) {
      log.warn("Không thể ghi audit log cho updateProduct: {}", e.getMessage());
    }

    return UpdateProductResponse.builder()
        .productId(saved.getProductId())
        .name(saved.getProductName())
        .categoryId(saved.getCategory() != null ? saved.getCategory().getCategoryId() : null)
        .brandId(saved.getBrand() != null ? saved.getBrand().getBrandId() : null)
        .updatedAt(
            saved.getUpdatedAt() != null
                ? saved.getUpdatedAt().toString()
                : LocalDateTime.now().toString())
        .build();
  }

  // =========================================================================
  // 4.7 POST /api/v1/admin/products/{id}/variants - Thêm biến thể SKU mới
  // =========================================================================
  @Transactional(rollbackFor = Exception.class)
  public VariantCreatedResponse createVariant(Long productId, CreateVariantRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    Product product =
        productRepository
            .findById(productId)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND,
                        "Không tìm thấy sản phẩm có ID " + productId + "!"));

    String sku = request.getSku().trim();
    if (productVariantRepository.existsBySku(sku)) {
      throw new AppException(
          ErrorCode.DUPLICATE_SKU, "Mã SKU '" + sku + "' đã tồn tại trong hệ thống!");
    }

    List<VariantSchemaField> schema = resolveEffectiveVariantSchema(product.getCategory());
    Map<String, Object> sanitizedAttrs =
        ProductVariantHelper.validateAndSanitizeVariant(
            sku,
            request.getColor(),
            request.getRamGb(),
            request.getRomGb(),
            request.getConnectionType(),
            request.getAttributes(),
            schema);

    List<ProductVariant> existingVariants =
        productVariantRepository.findByProduct_ProductId(productId);
    ProductVariantHelper.checkDuplicateVariantCombination(
        productId,
        request.getColor(),
        request.getRamGb(),
        request.getRomGb(),
        request.getConnectionType(),
        sanitizedAttrs,
        existingVariants);

    if (request.getListPrice() == null || request.getListPrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Giá niêm yết (listPrice) phải lớn hơn 0!");
    }
    if (request.getSalePrice() == null || request.getSalePrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Giá bán (salePrice) phải lớn hơn 0!");
    }
    if (request.getSalePrice().compareTo(request.getListPrice()) > 0) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Giá bán (salePrice) không được lớn hơn giá niêm yết (listPrice)!");
    }
    if (request.getInitialOnHandQty() == null || request.getInitialOnHandQty() <= 0) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Số lượng tồn ban đầu (initialOnHandQty) phải lớn hơn 0!");
    }

    BigDecimal salePrice = request.getSalePrice();
    BigDecimal compareAtPrice = request.getListPrice();

    String variantImageUrl = product.getThumbnailUrl();
    if (request.getImageUrl() != null && !request.getImageUrl().isBlank()) {
      ProductVariantHelper.validateImageUrlNotBase64(request.getImageUrl());
      variantImageUrl = request.getImageUrl().trim();
    }

    ProductVariant variant =
        ProductVariant.builder()
            .product(product)
            .sku(sku)
            .color(request.getColor())
            .ramGb(request.getRamGb())
            .romGb(request.getRomGb())
            .connectionType(request.getConnectionType())
            .attributes(sanitizedAttrs)
            .price(salePrice)
            .compareAtPrice(compareAtPrice)
            .status("ACTIVE")
            .imageUrl(variantImageUrl)
            .build();

    String variantName =
        ProductVariantHelper.buildVariantNameFromSchema(product.getProductName(), variant, schema);
    variant.setVariantName(variantName);

    ProductVariant savedVariant = productVariantRepository.save(variant);

    int onHand = request.getInitialOnHandQty() != null ? request.getInitialOnHandQty() : 0;
    int threshold = request.getMinThreshold() != null ? request.getMinThreshold() : 3;

    Inventory inventory =
        Inventory.builder()
            .variant(savedVariant)
            .quantity(onHand)
            .reservedQuantity(0)
            .minThreshold(threshold)
            .build();

    Inventory savedInventory = inventoryRepository.save(inventory);

    // Update product basePrice if new variant sale price is lower
    if (product.getBasePrice() == null
        || (savedVariant.getPrice() != null
            && product.getBasePrice().compareTo(savedVariant.getPrice()) > 0)) {
      product.setBasePrice(savedVariant.getPrice());
      productRepository.save(product);
    }

    // Audit Log
    try {
      auditLogRepository.log(
          operator,
          "CREATE_PRODUCT_VARIANT",
          "ProductVariant",
          savedVariant.getVariantId(),
          null,
          savedVariant.getSku());
    } catch (Exception e) {
      log.warn("Không thể ghi audit log cho createVariant: {}", e.getMessage());
    }

    return VariantCreatedResponse.builder()
        .variantId(savedVariant.getVariantId())
        .productId(product.getProductId())
        .sku(savedVariant.getSku())
        .color(savedVariant.getColor())
        .ramGb(savedVariant.getRamGb())
        .romGb(savedVariant.getRomGb())
        .listPrice(resolveVariantListPrice(savedVariant))
        .salePrice(savedVariant.getPrice())
        .imageUrl(savedVariant.getImageUrl())
        .isActive(true)
        .inventory(
            CreateProductResponse.InventorySummary.builder()
                .inventoryId(savedInventory.getInventoryId())
                .onHandQty(savedInventory.getOnHandQty())
                .reservedQty(savedInventory.getReservedQty())
                .availableQty(savedInventory.getAvailableQty())
                .minThreshold(savedInventory.getMinThreshold())
                .build())
        .createdAt(
            savedVariant.getCreatedAt() != null
                ? savedVariant.getCreatedAt().toString()
                : LocalDateTime.now().toString())
        .build();
  }

  // =========================================================================
  // 4.8 PUT /api/v1/admin/products/variants/{varId} - Điều chỉnh giá / bật tắt SKU / cập nhật thông
  // số
  // =========================================================================
  @Transactional(rollbackFor = Exception.class)
  public UpdateVariantResponse updateVariant(Long varId, UpdateVariantRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    ProductVariant variant =
        productVariantRepository
            .findById(varId)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.VARIANT_NOT_FOUND,
                        "Không tìm thấy biến thể có ID " + varId + "!"));

    BigDecimal oldPrice = variant.getPrice();
    String oldStatus = variant.getStatus();

    // 1. Mã SKU là định danh cố định của biến thể, tuyệt đối không được sửa sau khi tạo
    if (request.getSku() != null && !request.getSku().trim().equalsIgnoreCase(variant.getSku())) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Mã SKU biến thể là mã định danh duy nhất cố định trong hệ thống, không được phép chỉnh sửa sau khi tạo!");
    }

    // 2. Giá bán hiện hành (price) & Giá niêm yết gốc (compareAtPrice)
    if (request.getSalePrice() != null && request.getSalePrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Giá bán (salePrice) phải lớn hơn 0!");
    }
    if (request.getPrice() != null && request.getPrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Giá bán (price) phải lớn hơn 0!");
    }
    if (request.getListPrice() != null && request.getListPrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Giá niêm yết (listPrice) phải lớn hơn 0!");
    }
    if (request.getCompareAtPrice() != null
        && request.getCompareAtPrice().compareTo(BigDecimal.ZERO) <= 0) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST, "Giá niêm yết (compareAtPrice) phải lớn hơn 0!");
    }

    BigDecimal effectiveSalePrice =
        request.getSalePrice() != null
            ? request.getSalePrice()
            : (request.getPrice() != null ? request.getPrice() : request.getListPrice());
    BigDecimal effectiveListPrice =
        request.getCompareAtPrice() != null
            ? request.getCompareAtPrice()
            : (request.getListPrice() != null ? request.getListPrice() : effectiveSalePrice);

    BigDecimal finalSalePrice =
        effectiveSalePrice != null ? effectiveSalePrice : variant.getPrice();
    BigDecimal finalListPrice =
        effectiveListPrice != null
            ? effectiveListPrice
            : (variant.getCompareAtPrice() != null ? variant.getCompareAtPrice() : finalSalePrice);
    if (finalSalePrice != null
        && finalListPrice != null
        && finalSalePrice.compareTo(finalListPrice) > 0) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Giá bán (salePrice) không được lớn hơn giá niêm yết (listPrice)!");
    }

    if (effectiveSalePrice != null) {
      variant.setPrice(effectiveSalePrice);
    }
    if (effectiveListPrice != null) {
      variant.setCompareAtPrice(effectiveListPrice);
    } else if (effectiveSalePrice != null && variant.getCompareAtPrice() == null) {
      variant.setCompareAtPrice(effectiveSalePrice);
    }

    // 3. Trạng thái bán
    if (request.getIsActive() != null) {
      variant.setStatus(request.getIsActive() ? "ACTIVE" : "INACTIVE");
    }

    // 4. Cột vật lý
    if (request.getColor() != null) {
      variant.setColor(request.getColor());
    }
    if (request.getRamGb() != null) {
      variant.setRamGb(request.getRamGb());
    }
    if (request.getRomGb() != null) {
      variant.setRomGb(request.getRomGb());
    }
    if (request.getConnectionType() != null) {
      variant.setConnectionType(request.getConnectionType());
    }
    if (request.getImageUrl() != null && !request.getImageUrl().isBlank()) {
      ProductVariantHelper.validateImageUrlNotBase64(request.getImageUrl());
      variant.setImageUrl(request.getImageUrl());
    }

    // 5. Attributes và schema validation
    List<VariantSchemaField> schema =
        resolveEffectiveVariantSchema(variant.getProduct().getCategory());
    Map<String, Object> currentAttrs =
        request.getAttributes() != null ? request.getAttributes() : variant.getAttributes();
    Map<String, Object> sanitized =
        ProductVariantHelper.validateAndSanitizeVariant(
            variant.getSku(),
            variant.getColor(),
            variant.getRamGb(),
            variant.getRomGb(),
            variant.getConnectionType(),
            currentAttrs,
            schema);
    variant.setAttributes(sanitized);

    // Kiểm tra trùng tổ hợp biến thể với các biến thể khác cùng sản phẩm
    List<ProductVariant> otherVariants =
        productVariantRepository
            .findByProduct_ProductId(variant.getProduct().getProductId())
            .stream()
            .filter(v -> !v.getVariantId().equals(varId))
            .toList();
    ProductVariantHelper.checkDuplicateVariantCombination(
        variant.getProduct().getProductId(),
        variant.getColor(),
        variant.getRamGb(),
        variant.getRomGb(),
        variant.getConnectionType(),
        sanitized,
        otherVariants);

    variant.setVariantName(
        ProductVariantHelper.buildVariantNameFromSchema(
            variant.getProduct().getProductName(), variant, schema));

    ProductVariant updated = productVariantRepository.save(variant);

    // 6. Cập nhật minThreshold trên Inventory nếu có truyền
    if (request.getMinThreshold() != null) {
      inventoryRepository
          .findByVariant_VariantId(varId)
          .ifPresent(
              inv -> {
                inv.setMinThreshold(request.getMinThreshold());
                inventoryRepository.save(inv);
              });
    }

    Integer currentMinThreshold =
        inventoryRepository
            .findByVariant_VariantId(varId)
            .map(Inventory::getMinThreshold)
            .orElse(5);

    // 7. Tính lại product.basePrice = MIN(price) của các variant ACTIVE
    List<ProductVariant> allVariants =
        productVariantRepository.findByProduct_ProductId(variant.getProduct().getProductId());
    BigDecimal minActivePrice =
        allVariants.stream()
            .filter(v -> "ACTIVE".equalsIgnoreCase(v.getStatus()))
            .map(ProductVariant::getPrice)
            .filter(Objects::nonNull)
            .min(BigDecimal::compareTo)
            .orElse(variant.getPrice());
    Product product = variant.getProduct();
    product.setBasePrice(minActivePrice);
    productRepository.save(product);

    // 8. Audit Log
    try {
      auditLogRepository.log(
          operator,
          "UPDATE_PRODUCT_VARIANT",
          "ProductVariant",
          varId,
          "price=" + oldPrice + ",status=" + oldStatus,
          "price=" + updated.getPrice() + ",status=" + updated.getStatus());
    } catch (Exception e) {
      log.warn("Không thể ghi audit log cho updateVariant: {}", e.getMessage());
    }

    return UpdateVariantResponse.builder()
        .variantId(updated.getVariantId())
        .sku(updated.getSku())
        .variantName(updated.getVariantName())
        .color(updated.getColor())
        .ramGb(updated.getRamGb())
        .romGb(updated.getRomGb())
        .connectionType(updated.getConnectionType())
        .attributes(updated.getAttributes())
        .minThreshold(currentMinThreshold)
        .listPrice(
            updated.getCompareAtPrice() != null ? updated.getCompareAtPrice() : updated.getPrice())
        .salePrice(updated.getPrice())
        .imageUrl(updated.getImageUrl())
        .isActive("ACTIVE".equalsIgnoreCase(updated.getStatus()))
        .updatedAt(
            updated.getUpdatedAt() != null
                ? updated.getUpdatedAt().toString()
                : LocalDateTime.now().toString())
        .build();
  }

  // =========================================================================
  // 4.9 PATCH /api/v1/admin/products/{id}/status - Bật/tắt trạng thái kinh doanh
  // =========================================================================
  @Transactional(rollbackFor = Exception.class)
  public UpdateProductStatusResponse updateProductStatus(
      Long id, UpdateProductStatusRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();
    Product product =
        productRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND, "Không tìm thấy sản phẩm có ID " + id + "!"));

    String previousStatus = product.getStatus();
    String newStatus = request.getStatus() != null ? request.getStatus().trim().toUpperCase() : "";

    if (!List.of("ACTIVE", "INACTIVE", "DISCONTINUED").contains(newStatus)) {
      throw new AppException(
          ErrorCode.INVALID_PRODUCT_STATUS,
          "Trạng thái không hợp lệ. Chỉ chấp nhận: ACTIVE, INACTIVE, DISCONTINUED!");
    }

    product.setStatus(newStatus);
    Product saved = productRepository.save(product);

    if ("ACTIVE".equalsIgnoreCase(newStatus)
        && Boolean.TRUE.equals(request.getReactivateAllVariants())) {
      List<ProductVariant> variants = productVariantRepository.findByProduct_ProductId(id);
      for (ProductVariant v : variants) {
        v.setStatus("ACTIVE");
      }
      productVariantRepository.saveAll(variants);
    }

    String userEmail = operator.getEmail() != null ? operator.getEmail() : "admin@phoneshop.vn";
    try {
      String reasonText = request.getReason() != null ? " | Reason: " + request.getReason() : "";
      auditLogRepository.log(
          operator, "UPDATE_PRODUCT_STATUS", "Product", id, previousStatus, newStatus + reasonText);
    } catch (Exception e) {
      log.warn("Không thể ghi audit log cho updateProductStatus: {}", e.getMessage());
    }

    return UpdateProductStatusResponse.builder()
        .productId(saved.getProductId())
        .name(saved.getProductName())
        .previousStatus(previousStatus)
        .newStatus(newStatus)
        .reason(request.getReason())
        .updatedBy(userEmail)
        .updatedAt(
            saved.getUpdatedAt() != null
                ? saved.getUpdatedAt().toString()
                : LocalDateTime.now().toString())
        .build();
  }

  // =========================================================================
  // DELETE /api/v1/products/{productId}/images/{imageId} - Xóa ảnh sản phẩm & object MinIO sau
  // commit
  // =========================================================================
  @Transactional(rollbackFor = Exception.class)
  public void deleteProductImage(Long productId, Long imageId) {
    securityHelper.authenticateStaffOrAdmin();
    Product product =
        productRepository
            .findById(productId)
            .orElseThrow(
                () ->
                    new AppException(
                        ErrorCode.PRODUCT_NOT_FOUND,
                        "Không tìm thấy sản phẩm có ID " + productId + "!"));

    ProductImage image =
        productImageRepository
            .findByImageIdAndProduct_ProductId(imageId, productId)
            .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_IMAGE_NOT_FOUND));

    boolean wasPrimary = Boolean.TRUE.equals(image.getIsPrimary());
    String deletedUrl = image.getImageUrl();
    String bucket =
        image.getBucket() != null && !image.getBucket().isBlank() ? image.getBucket() : "products";
    String objectKey = image.getObjectKey();

    productImageRepository.delete(image);

    if (wasPrimary || Objects.equals(product.getThumbnailUrl(), deletedUrl)) {
      List<ProductImage> remaining =
          productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(productId).stream()
              .filter(img -> !Objects.equals(img.getImageId(), imageId))
              .toList();
      if (!remaining.isEmpty()) {
        ProductImage nextPrimary = remaining.get(0);
        nextPrimary.setIsPrimary(true);
        productImageRepository.save(nextPrimary);
        product.setThumbnailUrl(nextPrimary.getImageUrl());
      } else {
        product.setThumbnailUrl(null);
      }
      productRepository.save(product);
    }

    if (objectKey != null && !objectKey.isBlank()) {
      runAfterCommit(() -> minioStorageService.deleteObject(bucket, objectKey));
    }
  }

  // =========================================================================
  // HELPER METHODS
  // =========================================================================
  private UploadSessionData validateCompletedUploadSession(
      String uploadId, Long expectedProductId) {
    UploadSessionData session = tokenRedisService.getUploadSession(uploadId);
    if (session == null) {
      throw new AppException(
          ErrorCode.STORAGE_SESSION_NOT_FOUND,
          "Phiên tải ảnh '" + uploadId + "' không tồn tại hoặc đã hết hạn.");
    }
    if (!UploadSessionData.STATUS_COMPLETED.equals(session.getStatus())) {
      throw new AppException(
          ErrorCode.STORAGE_SESSION_INVALID,
          "Phiên tải ảnh '" + uploadId + "' chưa được xác nhận (COMPLETED).");
    }
    if (session.getProductId() != null
        && !Objects.equals(session.getProductId(), expectedProductId)) {
      throw new AppException(
          ErrorCode.STORAGE_SESSION_INVALID,
          "Phiên tải ảnh '" + uploadId + "' không thuộc sản phẩm hiện tại.");
    }
    User currentUser = null;
    try {
      currentUser = securityHelper.getCurrentUser();
    } catch (AppException e) {
      throw e;
    } catch (Exception ex) {
      log.debug("Không thể lấy currentUser trong phiên upload: {}", ex.getMessage());
    }
    if (currentUser != null
        && session.getOwnerId() != null
        && !Objects.equals(session.getOwnerId(), currentUser.getUserId())) {
      throw new AppException(
          ErrorCode.FORBIDDEN, "Bạn không có quyền sử dụng phiên tải ảnh của người dùng khác.");
    }
    return session;
  }

  private void runAfterCommit(Runnable action) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              action.run();
            }
          });
    } else {
      action.run();
    }
  }

  private record ResolvedImageData(
      String imageUrl,
      String bucket,
      String objectKey,
      String originalFileName,
      String contentType,
      Long fileSize,
      String etag,
      boolean isPrimary,
      int sortOrder) {}

  private record MinioObjectRef(String bucket, String objectKey) {}

  private static BigDecimal resolveVariantListPrice(ProductVariant variant) {
    if (variant == null) {
      return null;
    }
    return (variant.getCompareAtPrice() != null
            && variant.getCompareAtPrice().compareTo(BigDecimal.ZERO) > 0)
        ? variant.getCompareAtPrice()
        : variant.getPrice();
  }

  public List<VariantSchemaField> resolveEffectiveVariantSchema(Category category) {
    return ProductVariantHelper.resolveEffectiveVariantSchema(category);
  }

  private String generateUniqueSlug(String baseSlug, Long excludeProductId) {
    if (baseSlug == null || baseSlug.isBlank()) {
      baseSlug = "san-pham";
    }
    String slug = baseSlug;
    int count = 1;
    while (slugExists(slug, excludeProductId)) {
      slug = baseSlug + "-" + count;
      count++;
    }
    return slug;
  }

  private boolean slugExists(String slug, Long excludeProductId) {
    if (excludeProductId == null) {
      return productRepository.existsBySlug(slug);
    }
    return productRepository.existsBySlugAndProductIdNot(slug, excludeProductId);
  }
}
