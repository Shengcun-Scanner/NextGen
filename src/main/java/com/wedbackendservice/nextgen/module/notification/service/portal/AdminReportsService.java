package com.wedbackendservice.nextgen.module.notification.service.portal;

import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.RevenueAnalyticsResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.SlowMovingItemResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.SlowMovingReportResponse;
import com.wedbackendservice.nextgen.module.notification.dto.portal.response.TopSellingItemResponse;
import com.wedbackendservice.nextgen.module.order.entity.Order;
import com.wedbackendservice.nextgen.module.order.entity.OrderItem;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.order.repository.OrderRepository;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.repository.CategoryRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminReportsService {

  private final SecurityHelper securityHelper;
  private final OrderRepository orderRepository;
  private final OrderItemRepository orderItemRepository;
  private final InventoryRepository inventoryRepository;
  private final ProductVariantRepository productVariantRepository;
  private final ProductRepository productRepository;

  @Autowired(required = false)
  private CategoryRepository categoryRepository;

  @PersistenceContext
  private EntityManager entityManager;

  private BigDecimal toBigDecimal(Object val) {
    if (val instanceof BigDecimal bd) return bd;
    if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
    return BigDecimal.ZERO;
  }

  private LocalDateTime toLocalDateTime(Object val) {
    if (val instanceof LocalDateTime ldt) return ldt;
    if (val instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
    return null;
  }

  private List<Long> resolveDescendantCategoryIds(Long categoryId) {
    if (categoryId == null) {
      return List.of(-1L);
    }
    if (categoryRepository == null) {
      return List.of(categoryId);
    }
    List<Category> allCategories = categoryRepository.findAll();
    if (allCategories == null || allCategories.isEmpty()) {
      return List.of(categoryId);
    }
    Set<Long> matched = new LinkedHashSet<>();
    matched.add(categoryId);
    for (Category cat : allCategories) {
      Category cur = cat;
      int depth = 0;
      while (cur != null && depth < 10) {
        if (categoryId.equals(cur.getCategoryId())) {
          matched.add(cat.getCategoryId());
          break;
        }
        cur = cur.getParent();
        depth++;
      }
    }
    return new ArrayList<>(matched);
  }

  private Category resolveRootCategory(Long catId, Map<Long, Category> categoryMap) {
    Category cur = categoryMap.get(catId);
    int depth = 0;
    while (cur != null && cur.getParent() != null && depth < 10) {
      Category parent =
          cur.getParent().getCategoryId() != null
              ? categoryMap.getOrDefault(cur.getParent().getCategoryId(), cur.getParent())
              : cur.getParent();
      if (parent == cur) break;
      cur = parent;
      depth++;
    }
    return cur;
  }

  private boolean matchesCategory(Product product, Long categoryId) {
    if (categoryId == null) {
      return true;
    }
    if (product == null || product.getCategory() == null) {
      return false;
    }
    Category cur = product.getCategory();
    int depth = 0;
    while (cur != null && depth < 10) {
      if (categoryId.equals(cur.getCategoryId())) {
        return true;
      }
      cur = cur.getParent();
      depth++;
    }
    return false;
  }

  /**
   * BÁO CÁO 1: Danh sách Top 10 sản phẩm/biến thể bán chạy nhất và mang lại doanh thu cao nhất
   *
   * @param metric "REVENUE" (mặc định theo doanh thu) hoặc "UNITS" (theo số lượng đã bán)
   * @param scope "VARIANT" (theo biến thể SKU) hoặc "PRODUCT" (theo sản phẩm cha)
   * @param limit Số lượng kết quả lấy (mặc định 10)
   * @param timeRange "ALL", "MONTH" (30 ngày gần nhất), "7DAYS" (7 ngày gần nhất)
   * @param categoryId ID danh mục (tùy chọn)
   */
  @Transactional(readOnly = true)
  public List<TopSellingItemResponse> getTopSelling(
      String metric, String scope, int limit, String timeRange, Long categoryId) {
    securityHelper.authenticateStaffOrAdmin();

    int maxLimit = (limit <= 0 || limit > 50) ? 10 : limit;
    String safeMetric = StringUtils.hasText(metric) ? metric.trim().toUpperCase() : "REVENUE";
    String safeScope = StringUtils.hasText(scope) ? scope.trim().toUpperCase() : "VARIANT";

    LocalDateTime afterDate = null;
    if ("7DAYS".equalsIgnoreCase(timeRange)) {
      afterDate = LocalDateTime.now().minusDays(7);
    } else if ("MONTH".equalsIgnoreCase(timeRange)) {
      afterDate = LocalDateTime.now().minusDays(30);
    }

    boolean filterByCategory = categoryId != null;
    List<Long> queryCategoryIds = resolveDescendantCategoryIds(categoryId);

    if ("PRODUCT".equalsIgnoreCase(safeScope)) {
      List<Object[]> rawRows =
          orderItemRepository.aggregateTopSellingByProduct(
              afterDate, filterByCategory, queryCategoryIds);
      if (rawRows == null || rawRows.isEmpty()) {
        return Collections.emptyList();
      }

      List<ProductAggregator> aggregated = new ArrayList<>();
      BigDecimal totalAllRevenue = BigDecimal.ZERO;
      for (Object[] r : rawRows) {
        if (r == null || r[0] == null) continue;
        Long productId = ((Number) r[0]).longValue();
        long unitsSold = r[1] != null ? ((Number) r[1]).longValue() : 0L;
        BigDecimal revenue = toBigDecimal(r[2]);
        int orderCount = r[3] != null ? ((Number) r[3]).intValue() : 0;
        BigDecimal unitPrice = toBigDecimal(r[4]);

        ProductAggregator agg =
            new ProductAggregator(productId, "Sản phẩm #" + productId, null, unitPrice);
        agg.unitsSold = unitsSold;
        agg.totalRevenue = revenue;
        agg.orderCount = orderCount;
        aggregated.add(agg);
        totalAllRevenue = totalAllRevenue.add(revenue);
      }

      if (aggregated.isEmpty()) {
        return Collections.emptyList();
      }
      if (totalAllRevenue.compareTo(BigDecimal.ZERO) == 0) {
        totalAllRevenue = BigDecimal.ONE;
      }

      if ("UNITS".equalsIgnoreCase(safeMetric)) {
        aggregated.sort((a, b) -> Long.compare(b.unitsSold, a.unitsSold));
      } else {
        aggregated.sort((a, b) -> b.totalRevenue.compareTo(a.totalRevenue));
      }

      List<ProductAggregator> topAggs =
          aggregated.subList(0, Math.min(maxLimit, aggregated.size()));
      Set<Long> topProductIds =
          topAggs.stream().map(a -> a.productId).collect(Collectors.toSet());

      Map<Long, Product> productMap =
          productRepository.findAllById(topProductIds).stream()
              .filter(Objects::nonNull)
              .collect(Collectors.toMap(Product::getProductId, p -> p, (a, b) -> a));

      // Mỗi Inventory / ProductVariant chỉ cộng ĐÚNG 1 LẦN cho sản phẩm cha (khắc phục nhân bội theo số dòng đơn hàng)
      Map<Long, int[]> stockByProductId = new HashMap<>();
      Set<Long> countedVariantIds = new HashSet<>();
      List<Inventory> topInventories =
          inventoryRepository.findByVariant_Product_ProductIdIn(topProductIds);
      if (topInventories != null) {
        for (Inventory inv : topInventories) {
          if (inv == null || inv.getVariant() == null || inv.getVariant().getVariantId() == null) {
            continue;
          }
          if (!countedVariantIds.add(inv.getVariant().getVariantId())) {
            continue;
          }
          Long pId =
              inv.getVariant().getProduct() != null
                  ? inv.getVariant().getProduct().getProductId()
                  : null;
          if (pId == null) continue;
          int[] totals = stockByProductId.computeIfAbsent(pId, k -> new int[2]);
          totals[0] += inv.getOnHandQty();
          totals[1] += inv.getAvailableQty();
        }
      }

      List<TopSellingItemResponse> result = new ArrayList<>();
      int rank = 1;
      for (ProductAggregator agg : topAggs) {
        Product p = productMap.get(agg.productId);
        String pName = p != null && StringUtils.hasText(p.getProductName()) ? p.getProductName() : agg.productName;
        String img = p != null ? p.getThumbnailUrl() : agg.imageUrl;
        int[] stock = stockByProductId.getOrDefault(agg.productId, new int[2]);
        int share =
            agg.totalRevenue
                .multiply(BigDecimal.valueOf(100))
                .divide(totalAllRevenue, 0, RoundingMode.HALF_UP)
                .intValue();

        result.add(
            TopSellingItemResponse.builder()
                .rank(rank++)
                .productId(agg.productId)
                .variantId(agg.productId)
                .sku("SP-" + agg.productId)
                .productName(pName)
                .color("Tất cả biến thể")
                .rom("")
                .imageUrl(img)
                .unitPrice(agg.unitPrice)
                .unitsSold(agg.unitsSold)
                .totalRevenue(agg.totalRevenue)
                .revenueShare(share)
                .onHandQty(stock[0])
                .availableQty(stock[1])
                .orderCount(agg.orderCount)
                .build());
      }
      return result;
    } else {
      List<Object[]> rawRows =
          orderItemRepository.aggregateTopSellingByVariant(
              afterDate, filterByCategory, queryCategoryIds);
      if (rawRows == null || rawRows.isEmpty()) {
        return Collections.emptyList();
      }

      List<VariantAggregator> aggregated = new ArrayList<>();
      BigDecimal totalAllRevenue = BigDecimal.ZERO;
      for (Object[] r : rawRows) {
        if (r == null || r[0] == null) continue;
        Long variantId = ((Number) r[0]).longValue();
        Long productId = r[1] != null ? ((Number) r[1]).longValue() : 1L;
        long unitsSold = r[2] != null ? ((Number) r[2]).longValue() : 0L;
        BigDecimal revenue = toBigDecimal(r[3]);
        int orderCount = r[4] != null ? ((Number) r[4]).intValue() : 0;
        BigDecimal unitPrice = toBigDecimal(r[5]);

        VariantAggregator agg =
            new VariantAggregator(
                variantId, productId, "SKU-" + variantId, null, null, null, null, unitPrice, 0, 0);
        agg.unitsSold = unitsSold;
        agg.totalRevenue = revenue;
        agg.orderCount = orderCount;
        aggregated.add(agg);
        totalAllRevenue = totalAllRevenue.add(revenue);
      }

      if (aggregated.isEmpty()) {
        return Collections.emptyList();
      }
      if (totalAllRevenue.compareTo(BigDecimal.ZERO) == 0) {
        totalAllRevenue = BigDecimal.ONE;
      }

      if ("UNITS".equalsIgnoreCase(safeMetric)) {
        aggregated.sort((a, b) -> Long.compare(b.unitsSold, a.unitsSold));
      } else {
        aggregated.sort((a, b) -> b.totalRevenue.compareTo(a.totalRevenue));
      }

      List<VariantAggregator> topAggs =
          aggregated.subList(0, Math.min(maxLimit, aggregated.size()));
      Set<Long> topVariantIds =
          topAggs.stream().map(a -> a.variantId).collect(Collectors.toSet());

      Map<Long, ProductVariant> variantMap =
          productVariantRepository.findAllById(topVariantIds).stream()
              .filter(Objects::nonNull)
              .collect(Collectors.toMap(ProductVariant::getVariantId, v -> v, (a, b) -> a));

      Map<Long, Inventory> inventoryMap =
          inventoryRepository.findByVariant_VariantIdIn(topVariantIds).stream()
              .filter(i -> i.getVariant() != null)
              .collect(Collectors.toMap(i -> i.getVariant().getVariantId(), i -> i, (a, b) -> a));

      List<TopSellingItemResponse> result = new ArrayList<>();
      int rank = 1;
      for (VariantAggregator agg : topAggs) {
        ProductVariant variant = variantMap.get(agg.variantId);
        Product prod = variant != null ? variant.getProduct() : null;
        String sku = variant != null && StringUtils.hasText(variant.getSku()) ? variant.getSku() : agg.sku;
        String pName = prod != null ? prod.getProductName() : (variant != null ? variant.getVariantName() : "Sản phẩm");
        String color = variant != null ? variant.getColor() : "";
        String rom = variant != null && variant.getRomGb() != null ? variant.getRomGb() + "GB" : "";
        String img = variant != null && StringUtils.hasText(variant.getImageUrl())
            ? variant.getImageUrl()
            : (prod != null ? prod.getThumbnailUrl() : null);
        Inventory inv = inventoryMap.get(agg.variantId);
        int onHand = inv != null ? inv.getOnHandQty() : 0;
        int avail = inv != null ? inv.getAvailableQty() : 0;

        int share =
            agg.totalRevenue
                .multiply(BigDecimal.valueOf(100))
                .divide(totalAllRevenue, 0, RoundingMode.HALF_UP)
                .intValue();

        result.add(
            TopSellingItemResponse.builder()
                .rank(rank++)
                .productId(agg.productId)
                .variantId(agg.variantId)
                .sku(sku)
                .productName(pName)
                .color(color)
                .rom(rom)
                .imageUrl(img)
                .unitPrice(agg.unitPrice)
                .unitsSold(agg.unitsSold)
                .totalRevenue(agg.totalRevenue)
                .revenueShare(share)
                .onHandQty(onHand)
                .availableQty(avail)
                .orderCount(agg.orderCount)
                .build());
      }
      return result;
    }
  }

  /**
   * BÁO CÁO 2: Danh sách sản phẩm bán chậm, tồn kho lâu ngày để có chính sách xả hàng
   *
   * @param minDays Số ngày lưu kho tối thiểu để coi là tồn lâu (mặc định 30 ngày)
   * @param maxUnitsSold Số lượng bán tối đa để coi là bán chậm (mặc định 2 máy)
   * @param keyword Từ khóa tìm kiếm theo tên hoặc SKU
   * @param severity Mức độ cảnh báo: "ALL", "CRITICAL", "WARNING"
   * @param sortBy "CAPITAL" (Vốn đọng nhiều nhất), "STOCK" (Số lượng tồn nhiều nhất), "AGE" (Tuổi
   *     tồn kho)
   */
  @Transactional(readOnly = true)
  public SlowMovingReportResponse getSlowMoving(
      Integer minDays,
      Integer maxUnitsSold,
      String keyword,
      String severity,
      String sortBy,
      Long categoryId) {
    securityHelper.authenticateStaffOrAdmin();

    int thresholdDays = minDays != null && minDays > 0 ? minDays : 30;
    int thresholdSold = maxUnitsSold != null && maxUnitsSold >= 0 ? maxUnitsSold : 2;

    // 1. Tính tổng số lượng đã bán của từng variant bằng SQL GROUP BY (tránh nạp toàn bộ Order/OrderItem)
    Map<Long, Long> variantSoldMap = new HashMap<>();
    List<Object[]> soldRows = orderItemRepository.sumSoldUnitsByVariantForValidOrders();
    if (soldRows != null) {
      for (Object[] row : soldRows) {
        if (row != null && row[0] != null) {
          long vId = ((Number) row[0]).longValue();
          long qty = row[1] != null ? ((Number) row[1]).longValue() : 0L;
          variantSoldMap.put(vId, qty);
        }
      }
    }

    // 2. Quét các bản ghi tồn kho có hàng thực tế vật lý (onHandQty > 0)
    Set<Long> allowedCategoryIds =
        categoryId != null && categoryRepository != null
            ? new HashSet<>(resolveDescendantCategoryIds(categoryId))
            : null;
    List<Inventory> allInventories =
        queryInventoriesWithStockPositive(allowedCategoryIds, categoryId, keyword);
    List<SlowMovingItemResponse> slowItems = new ArrayList<>();
    LocalDateTime now = LocalDateTime.now();

    for (Inventory inv : allInventories) {
      ProductVariant variant = inv.getVariant();
      if (variant == null) continue;

      int onHand = inv.getOnHandQty();
      if (onHand <= 0) continue; // Chỉ phân tích sản phẩm còn tồn kho

      Product product = variant.getProduct();
      boolean categoryMatched =
          allowedCategoryIds != null
              ? (product != null
                  && product.getCategory() != null
                  && allowedCategoryIds.contains(product.getCategory().getCategoryId()))
              : matchesCategory(product, categoryId);
      if (!categoryMatched) {
        continue;
      }
      Long vId = variant.getVariantId();
      long unitsSold = variantSoldMap.getOrDefault(vId, 0L);

      // Tính số ngày tồn kho thực tế
      LocalDateTime createdAt =
          variant.getCreatedAt() != null
              ? variant.getCreatedAt()
              : (inv.getUpdatedAt() != null ? inv.getUpdatedAt() : now.minusDays(45));
      int daysInStock = (int) Math.max(1, Duration.between(createdAt, now).toDays());

      // Tiêu chuẩn hàng bán chậm: bán <= thresholdSold hoặc ngày tồn kho >= thresholdDays
      boolean isSlow =
          (unitsSold <= thresholdSold && onHand >= 4)
              || (unitsSold == 0)
              || (daysInStock >= thresholdDays);
      if (!isSlow) continue;

      BigDecimal unitPrice =
          variant.getPrice() != null
              ? variant.getPrice()
              : (variant.getCompareAtPrice() != null
                  ? variant.getCompareAtPrice()
                  : BigDecimal.valueOf(15000000));
      BigDecimal tiedCapital = unitPrice.multiply(BigDecimal.valueOf(onHand));

      // Xác định mức độ cảnh báo và chính sách xả kho
      String itemSeverity = "ATTENTION";
      String policy = "Ưu đãi Flash Sale giảm 15% kích cầu cuối tuần";
      int discountPct = 15;

      if (unitsSold == 0
          && (onHand >= 10
              || tiedCapital.compareTo(BigDecimal.valueOf(50000000)) >= 0
              || daysInStock >= 60)) {
        itemSeverity = "CRITICAL";
        policy = "Xả kho khẩn cấp: Giảm sốc 25% - 30% trong 48H thu hồi vốn";
        discountPct = 25;
      } else if (unitsSold <= 2 && (onHand >= 5 || daysInStock >= 45)) {
        itemSeverity = "WARNING";
        policy = "Tạo Combo trợ giá phụ kiện & Giảm trực tiếp 20% xả hàng";
        discountPct = 20;
      }

      // Lọc theo keyword nếu có
      String pName = product != null ? product.getProductName() : variant.getVariantName();
      String sku = variant.getSku();
      if (StringUtils.hasText(keyword)) {
        String q = keyword.trim().toLowerCase();
        boolean matchName = pName != null && pName.toLowerCase().contains(q);
        boolean matchSku = sku != null && sku.toLowerCase().contains(q);
        if (!matchName && !matchSku) {
          continue;
        }
      }

      // Lọc theo severity nếu có
      if (StringUtils.hasText(severity) && !"ALL".equalsIgnoreCase(severity)) {
        if (!severity.trim().equalsIgnoreCase(itemSeverity)) {
          continue;
        }
      }

      slowItems.add(
          SlowMovingItemResponse.builder()
              .productId(product != null ? product.getProductId() : 1L)
              .variantId(vId)
              .sku(sku)
              .productName(pName != null ? pName : "Sản phẩm công nghệ")
              .color(variant.getColor())
              .rom(variant.getRomGb() != null ? variant.getRomGb() + "GB" : "")
              .imageUrl(
                  variant.getImageUrl() != null
                      ? variant.getImageUrl()
                      : (product != null ? product.getThumbnailUrl() : ""))
              .onHandQty(onHand)
              .availableQty(inv.getAvailableQty())
              .unitPrice(unitPrice)
              .unitsSold(unitsSold)
              .tiedCapital(tiedCapital)
              .daysInStock(daysInStock)
              .severity(itemSeverity)
              .recommendedPolicy(policy)
              .suggestedDiscountPercent(discountPct)
              .build());
    }

    // 3. Sắp xếp kết quả
    String safeSort = StringUtils.hasText(sortBy) ? sortBy.trim().toUpperCase() : "CAPITAL";
    if ("STOCK".equalsIgnoreCase(safeSort)) {
      slowItems.sort((a, b) -> Integer.compare(b.getOnHandQty(), a.getOnHandQty()));
    } else if ("AGE".equalsIgnoreCase(safeSort)) {
      slowItems.sort((a, b) -> Integer.compare(b.getDaysInStock(), a.getDaysInStock()));
    } else {
      slowItems.sort((a, b) -> b.getTiedCapital().compareTo(a.getTiedCapital()));
    }

    BigDecimal totalCapital =
        slowItems.stream()
            .map(SlowMovingItemResponse::getTiedCapital)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    long totalStock = slowItems.stream().mapToLong(SlowMovingItemResponse::getOnHandQty).sum();

    return SlowMovingReportResponse.builder()
        .items(slowItems)
        .totalCount(slowItems.size())
        .totalSlowCapital(totalCapital)
        .totalSlowStock(totalStock)
        .build();
  }

  private List<Inventory> queryInventoriesWithStockPositive(
      Set<Long> allowedCategoryIds, Long categoryId, String keyword) {
    if (entityManager == null) {
      return inventoryRepository.findWithStockPositive();
    }
    StringBuilder jpql =
        new StringBuilder(
            "SELECT i FROM Inventory i "
                + "JOIN FETCH i.variant v "
                + "LEFT JOIN FETCH v.product p "
                + "WHERE i.quantity > 0");
    if (allowedCategoryIds != null && !allowedCategoryIds.isEmpty()) {
      jpql.append(" AND p.category.categoryId IN :categoryIds");
    } else if (categoryId != null) {
      jpql.append(" AND p.category.categoryId = :singleCategoryId");
    }
    if (StringUtils.hasText(keyword)) {
      jpql.append(" AND (LOWER(p.productName) LIKE :kw OR LOWER(v.sku) LIKE :kw)");
    }
    TypedQuery<Inventory> query = entityManager.createQuery(jpql.toString(), Inventory.class);
    if (allowedCategoryIds != null && !allowedCategoryIds.isEmpty()) {
      query.setParameter("categoryIds", allowedCategoryIds);
    } else if (categoryId != null) {
      query.setParameter("singleCategoryId", categoryId);
    }
    if (StringUtils.hasText(keyword)) {
      query.setParameter("kw", "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%");
    }
    return query.getResultList();
  }

  // =========================================================================
  // HELPER AGGREGATION CLASSES
  // =========================================================================
  private static class VariantAggregator {
    Long variantId;
    Long productId;
    String sku;
    String productName;
    String color;
    String rom;
    String imageUrl;
    long unitsSold;
    BigDecimal totalRevenue = BigDecimal.ZERO;
    int orderCount;
    BigDecimal unitPrice;
    int onHandQty;
    int availableQty;

    VariantAggregator(
        Long variantId,
        Long productId,
        String sku,
        String productName,
        String color,
        String rom,
        String imageUrl,
        BigDecimal unitPrice,
        int onHandQty,
        int availableQty) {
      this.variantId = variantId;
      this.productId = productId;
      this.sku = sku;
      this.productName = productName;
      this.color = color;
      this.rom = rom;
      this.imageUrl = imageUrl;
      this.unitPrice = unitPrice;
      this.onHandQty = onHandQty;
      this.availableQty = availableQty;
    }
  }

  private static class ProductAggregator {
    Long productId;
    String productName;
    String imageUrl;
    BigDecimal unitPrice;
    long unitsSold;
    BigDecimal totalRevenue = BigDecimal.ZERO;
    int orderCount;

    ProductAggregator(Long productId, String productName, String imageUrl, BigDecimal unitPrice) {
      this.productId = productId;
      this.productName = productName;
      this.imageUrl = imageUrl;
      this.unitPrice = unitPrice;
    }
  }

  private static class CategoryRevAgg {
    Long categoryId;
    String categoryName;
    BigDecimal revenue = BigDecimal.ZERO;
    long unitsSold = 0;

    CategoryRevAgg(Long categoryId, String categoryName) {
      this.categoryId = categoryId;
      this.categoryName = categoryName;
    }
  }

  private static class BrandRevAgg {
    Long brandId;
    String brandName;
    BigDecimal revenue = BigDecimal.ZERO;
    long unitsSold = 0;

    BrandRevAgg(Long brandId, String brandName) {
      this.brandId = brandId;
      this.brandName = brandName;
    }
  }

  /**
   * BÁO CÁO 3: Thống kê biểu đồ doanh thu theo Ngày, Tuần, Tháng, theo Danh mục và Thương hiệu
   */
  @Transactional(readOnly = true)
  public RevenueAnalyticsResponse getRevenueAnalytics(String period) {
    securityHelper.authenticateStaffOrAdmin();

    String safePeriod = StringUtils.hasText(period) ? period.trim().toUpperCase() : "DAY";

    // Tổng hợp toàn thời gian từ các đơn hàng COMPLETED trực tiếp bằng SQL (khớp với KPI tổng quan)
    long allTimeTotalOrders = 0L;
    BigDecimal allTimeTotalRevenue = BigDecimal.ZERO;
    List<Object[]> allTimeRows = orderRepository.getCompletedOrderTotals();
    if (allTimeRows != null && !allTimeRows.isEmpty() && allTimeRows.get(0) != null) {
      Object[] t = allTimeRows.get(0);
      allTimeTotalOrders = t[0] != null ? ((Number) t[0]).longValue() : 0L;
      allTimeTotalRevenue = toBigDecimal(t[1]);
    }

    LocalDateTime now = LocalDateTime.now();
    LocalDateTime periodCutoff;
    if ("WEEK".equalsIgnoreCase(safePeriod)) {
      periodCutoff =
          now.minusWeeks(3)
              .toLocalDate()
              .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
              .atStartOfDay();
    } else if ("MONTH".equalsIgnoreCase(safePeriod)) {
      periodCutoff = now.minusMonths(5).toLocalDate().withDayOfMonth(1).atStartOfDay();
    } else {
      periodCutoff = now.minusDays(6).toLocalDate().atStartOfDay();
    }

    LocalDateTime prevMonthStart = now.minusMonths(1).toLocalDate().withDayOfMonth(1).atStartOfDay();
    LocalDateTime earliest = periodCutoff.isBefore(prevMonthStart) ? periodCutoff : prevMonthStart;

    // 1. Timeline & MoM growth từ projection [createdAt, finalAmount] giới hạn theo earliest
    List<Object[]> orderDateRows = orderRepository.findCompletedOrderDateAndAmountAfter(earliest);
    if (orderDateRows == null) {
      orderDateRows = Collections.emptyList();
    }

    DateTimeFormatter dayFmt = DateTimeFormatter.ofPattern("dd/MM");
    DateTimeFormatter dateKeyFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    DateTimeFormatter monthFmt = DateTimeFormatter.ofPattern("'Tháng' MM/yyyy");
    DateTimeFormatter monthKeyFmt = DateTimeFormatter.ofPattern("yyyy-MM");

    Map<String, RevenueAnalyticsResponse.RevenueTimelinePoint> timelineMap = new LinkedHashMap<>();

    if ("WEEK".equalsIgnoreCase(safePeriod)) {
      for (int i = 3; i >= 0; i--) {
        LocalDateTime target = now.minusWeeks(i);
        int week = target.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
        int year = target.get(IsoFields.WEEK_BASED_YEAR);
        String key = year + "-W" + (week < 10 ? "0" + week : week);
        String label = "Tuần " + week;
        timelineMap.put(
            key,
            RevenueAnalyticsResponse.RevenueTimelinePoint.builder()
                .date(key)
                .label(label)
                .revenue(BigDecimal.ZERO)
                .orderCount(0L)
                .build());
      }
    } else if ("MONTH".equalsIgnoreCase(safePeriod)) {
      for (int i = 5; i >= 0; i--) {
        LocalDateTime target = now.minusMonths(i);
        String key = target.format(monthKeyFmt);
        String label = target.format(monthFmt);
        timelineMap.put(
            key,
            RevenueAnalyticsResponse.RevenueTimelinePoint.builder()
                .date(key)
                .label(label)
                .revenue(BigDecimal.ZERO)
                .orderCount(0L)
                .build());
      }
    } else {
      for (int i = 6; i >= 0; i--) {
        LocalDateTime target = now.minusDays(i);
        String key = target.format(dateKeyFmt);
        String label = target.format(dayFmt);
        timelineMap.put(
            key,
            RevenueAnalyticsResponse.RevenueTimelinePoint.builder()
                .date(key)
                .label(label)
                .revenue(BigDecimal.ZERO)
                .orderCount(0L)
                .build());
      }
    }

    long totalOrders = 0L;
    BigDecimal totalRevenue = BigDecimal.ZERO;
    LocalDateTime prevMonthDt = now.minusMonths(1);
    BigDecimal currentMonthRev = BigDecimal.ZERO;
    BigDecimal prevMonthRev = BigDecimal.ZERO;

    for (Object[] row : orderDateRows) {
      if (row == null) {
        continue;
      }
      LocalDateTime dt = toLocalDateTime(row[0]);
      if (dt == null) {
        continue;
      }
      BigDecimal amt = toBigDecimal(row[1]);

      if (dt.getYear() == now.getYear() && dt.getMonth() == now.getMonth()) {
        currentMonthRev = currentMonthRev.add(amt);
      } else if (dt.getYear() == prevMonthDt.getYear()
          && dt.getMonth() == prevMonthDt.getMonth()) {
        prevMonthRev = prevMonthRev.add(amt);
      }

      if (dt.isBefore(periodCutoff)) {
        continue;
      }

      String key;
      if ("WEEK".equalsIgnoreCase(safePeriod)) {
        int week = dt.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
        int year = dt.get(IsoFields.WEEK_BASED_YEAR);
        key = year + "-W" + (week < 10 ? "0" + week : week);
      } else if ("MONTH".equalsIgnoreCase(safePeriod)) {
        key = dt.format(monthKeyFmt);
      } else {
        key = dt.format(dateKeyFmt);
      }

      RevenueAnalyticsResponse.RevenueTimelinePoint pt = timelineMap.get(key);
      if (pt != null) {
        pt.setRevenue(pt.getRevenue().add(amt));
        pt.setOrderCount(pt.getOrderCount() + 1);
        totalOrders++;
        totalRevenue = totalRevenue.add(amt);
      }
    }

    List<RevenueAnalyticsResponse.RevenueTimelinePoint> timelineList =
        timelineMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(Map.Entry::getValue)
            .toList();

    Double momGrowth = null;
    if (prevMonthRev.compareTo(BigDecimal.ZERO) > 0) {
      double pct =
          currentMonthRev.subtract(prevMonthRev).doubleValue()
              / prevMonthRev.doubleValue()
              * 100.0;
      momGrowth = Math.round(pct * 10.0) / 10.0;
    }

    if (totalOrders <= 0L) {
      return RevenueAnalyticsResponse.builder()
          .period(safePeriod)
          .allTimeTotalRevenue(allTimeTotalRevenue)
          .allTimeTotalOrders(allTimeTotalOrders)
          .totalRevenue(BigDecimal.ZERO)
          .totalOrders(0L)
          .averageOrderValue(BigDecimal.ZERO)
          .monthOverMonthGrowthPercent(momGrowth)
          .timeline(timelineList)
          .byCategory(Collections.emptyList())
          .byBrand(Collections.emptyList())
          .build();
    }

    BigDecimal avgOrderValue =
        totalRevenue.divide(BigDecimal.valueOf(totalOrders), 0, RoundingMode.HALF_UP);
    final BigDecimal finalTotalRevenue = totalRevenue;

    // 2. Phân bổ doanh thu theo Danh mục gốc & Thương hiệu trong đúng periodCutoff
    Map<Long, Category> categoryMap = new HashMap<>();
    if (categoryRepository != null) {
      for (Category cat : categoryRepository.findAll()) {
        if (cat != null && cat.getCategoryId() != null) {
          categoryMap.put(cat.getCategoryId(), cat);
        }
      }
    }

    Map<String, CategoryRevAgg> catMap = new HashMap<>();
    List<Object[]> catRows = orderItemRepository.aggregateCompletedRevenueByCategoryAfter(periodCutoff);
    if (catRows != null) {
      for (Object[] r : catRows) {
        if (r == null) continue;
        Long rawCatId = r[0] != null ? ((Number) r[0]).longValue() : 0L;
        String rawCatName = r[1] != null ? r[1].toString() : "Khác";
        BigDecimal rawRev = toBigDecimal(r[2]);
        long units = r[3] != null ? ((Number) r[3]).longValue() : 0L;

        Category root = rawCatId > 0 ? resolveRootCategory(rawCatId, categoryMap) : null;
        Long resolvedId = root != null ? root.getCategoryId() : rawCatId;
        String resolvedName =
            root != null && StringUtils.hasText(root.getCategoryName())
                ? root.getCategoryName()
                : rawCatName;

        CategoryRevAgg agg =
            catMap.computeIfAbsent(resolvedName, k -> new CategoryRevAgg(resolvedId, k));
        agg.revenue = agg.revenue.add(rawRev);
        agg.unitsSold += units;
      }
    }

    BigDecimal totalCatRaw =
        catMap.values().stream().map(a -> a.revenue).reduce(BigDecimal.ZERO, BigDecimal::add);
    double safeCatTotal =
        totalCatRaw.compareTo(BigDecimal.ZERO) > 0 ? totalCatRaw.doubleValue() : 1.0;

    List<RevenueAnalyticsResponse.RevenueCategoryBreakdown> categoryBreakdowns =
        catMap.values().stream()
            .map(
                c -> {
                  BigDecimal normalizedRev =
                      totalCatRaw.compareTo(BigDecimal.ZERO) > 0
                              && totalCatRaw.compareTo(finalTotalRevenue) != 0
                          ? c.revenue
                              .multiply(finalTotalRevenue)
                              .divide(totalCatRaw, 0, RoundingMode.HALF_UP)
                          : c.revenue;
                  return RevenueAnalyticsResponse.RevenueCategoryBreakdown.builder()
                      .categoryId(c.categoryId)
                      .categoryName(c.categoryName)
                      .revenue(normalizedRev)
                      .unitsSold(c.unitsSold)
                      .percentage(
                          Math.round((c.revenue.doubleValue() / safeCatTotal * 100.0) * 10.0)
                              / 10.0)
                      .build();
                })
            .sorted((a, b) -> b.getRevenue().compareTo(a.getRevenue()))
            .toList();

    Map<String, BrandRevAgg> brandMap = new HashMap<>();
    List<Object[]> brandRows = orderItemRepository.aggregateCompletedRevenueByBrandAfter(periodCutoff);
    if (brandRows != null) {
      for (Object[] r : brandRows) {
        if (r == null) continue;
        Long bId = r[0] != null ? ((Number) r[0]).longValue() : 0L;
        String bName = r[1] != null ? r[1].toString() : "Khác";
        BigDecimal rawRev = toBigDecimal(r[2]);
        long units = r[3] != null ? ((Number) r[3]).longValue() : 0L;

        BrandRevAgg agg = brandMap.computeIfAbsent(bName, k -> new BrandRevAgg(bId, k));
        agg.revenue = agg.revenue.add(rawRev);
        agg.unitsSold += units;
      }
    }

    BigDecimal totalBrandRaw =
        brandMap.values().stream().map(a -> a.revenue).reduce(BigDecimal.ZERO, BigDecimal::add);
    double safeBrandTotal =
        totalBrandRaw.compareTo(BigDecimal.ZERO) > 0 ? totalBrandRaw.doubleValue() : 1.0;

    List<RevenueAnalyticsResponse.RevenueBrandBreakdown> brandBreakdowns =
        brandMap.values().stream()
            .map(
                b -> {
                  BigDecimal normalizedRev =
                      totalBrandRaw.compareTo(BigDecimal.ZERO) > 0
                              && totalBrandRaw.compareTo(finalTotalRevenue) != 0
                          ? b.revenue
                              .multiply(finalTotalRevenue)
                              .divide(totalBrandRaw, 0, RoundingMode.HALF_UP)
                          : b.revenue;
                  return RevenueAnalyticsResponse.RevenueBrandBreakdown.builder()
                      .brandId(b.brandId)
                      .brandName(b.brandName)
                      .revenue(normalizedRev)
                      .unitsSold(b.unitsSold)
                      .percentage(
                          Math.round((b.revenue.doubleValue() / safeBrandTotal * 100.0) * 10.0)
                              / 10.0)
                      .build();
                })
            .sorted((a, b) -> b.getRevenue().compareTo(a.getRevenue()))
            .toList();

    return RevenueAnalyticsResponse.builder()
        .period(safePeriod)
        .allTimeTotalRevenue(allTimeTotalRevenue)
        .allTimeTotalOrders(allTimeTotalOrders)
        .totalRevenue(totalRevenue)
        .totalOrders(totalOrders)
        .averageOrderValue(avgOrderValue)
        .monthOverMonthGrowthPercent(momGrowth)
        .timeline(timelineList)
        .byCategory(categoryBreakdowns)
        .byBrand(brandBreakdowns)
        .build();
  }
}
