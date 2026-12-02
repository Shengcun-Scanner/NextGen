package com.wedbackendservice.nextgen.module.product.service;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.service.StorageFileService;
import com.wedbackendservice.nextgen.module.product.dto.client.response.BrandResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.CategoryResponse;
import com.wedbackendservice.nextgen.module.product.dto.client.response.VariantSchemaField;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.BrandRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.CategoryRequest;
import com.wedbackendservice.nextgen.module.product.entity.Brand;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import com.wedbackendservice.nextgen.module.product.mapper.BrandMapper;
import com.wedbackendservice.nextgen.module.product.mapper.CategoryMapper;
import com.wedbackendservice.nextgen.module.product.repository.BrandRepository;
import com.wedbackendservice.nextgen.module.product.repository.CategoryRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductRepository;
import com.wedbackendservice.nextgen.module.user.entity.User;
import com.wedbackendservice.nextgen.module.user.enums.Role;
import java.time.LocalDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class CategoriesAndBrandsService {

  private final SecurityHelper securityHelper;
  private final CategoryRepository categoryRepository;
  private final BrandRepository brandRepository;
  private final ProductRepository productRepository;
  private final AuditLogRepository auditLogRepository;
  private final CategoryMapper categoryMapper;
  private final BrandMapper brandMapper;
  private final StorageFileService storageFileService;

  // =========================================================================
  // CATEGORIES
  // =========================================================================

  /** API 3.1: Lấy cây danh mục phân cấp cha/con (Public, bảo vệ includeHidden) */
  @Transactional(readOnly = true)
  public List<CategoryResponse> getCategoriesTree(boolean includeHidden) {
    boolean canSeeHidden = includeHidden && isStaffOrAdmin();

    List<Category> allCategories =
        canSeeHidden ? categoryRepository.findAll() : categoryRepository.findAllActive();

    Map<Long, Integer> productCountMap = getCategoryProductCounts();

    Map<Long, List<CategoryResponse>> childrenMap = new HashMap<>();
    List<CategoryResponse> rootResponses = new ArrayList<>();

    for (Category cat : allCategories) {
      int count = productCountMap.getOrDefault(cat.getCategoryId(), 0);
      CategoryResponse resp = categoryMapper.tocategoryResponse(cat);
      resp.setProductCount(count);
      resp.setChildren(new ArrayList<>());
      resp.setEffectiveVariantSchema(ProductVariantHelper.resolveEffectiveVariantSchema(cat));

      if (cat.getParent() == null) {
        rootResponses.add(resp);
      } else {
        Long parentId = cat.getParent().getCategoryId();
        childrenMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(resp);
      }
    }

    rootResponses.sort(Comparator.comparing(CategoryResponse::getCategoryId));

    for (CategoryResponse root : rootResponses) {
      attachChildrenAndSumCounts(root, childrenMap);
    }

    return rootResponses;
  }

  private int attachChildrenAndSumCounts(
      CategoryResponse parent, Map<Long, List<CategoryResponse>> childrenMap) {
    List<CategoryResponse> children =
        childrenMap.getOrDefault(parent.getCategoryId(), new ArrayList<>());
    children.sort(Comparator.comparing(CategoryResponse::getCategoryId));
    parent.setChildren(children);

    int totalCount = parent.getProductCount() != null ? parent.getProductCount() : 0;
    for (CategoryResponse child : children) {
      totalCount += attachChildrenAndSumCounts(child, childrenMap);
    }
    parent.setProductCount(totalCount);
    return totalCount;
  }

  /** API 3.2: Chi tiết danh mục sản phẩm (Public, chặn ẩn với khách vãng lai) */
  @Transactional(readOnly = true)
  public CategoryResponse getCategoryById(Long id) {
    Category cat =
        categoryRepository
            .findById(id)
            .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

    if (!isStaffOrAdmin() && !CategoryVisibilityHelper.isCategoryTreeVisible(cat)) {
      throw new AppException(ErrorCode.CATEGORY_NOT_FOUND);
    }

    int productCount = (int) productRepository.countByCategory_CategoryId(id);
    CategoryResponse resp = categoryMapper.tocategoryResponse(cat);
    resp.setProductCount(productCount);
    resp.setEffectiveVariantSchema(ProductVariantHelper.resolveEffectiveVariantSchema(cat));
    return resp;
  }

  /** API 3.3: Tạo mới danh mục sản phẩm (STAFF / ADMIN) */
  @Transactional
  public CategoryResponse createCategory(CategoryRequest request) {
    User operator = securityHelper.getCurrentUser();

    if (request.getName() == null || request.getName().trim().isBlank()) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Tên danh mục không được để trống");
    }
    String categoryName = request.getName().trim();

    Category parent = null;
    if (request.getParentId() != null) {
      parent =
          categoryRepository
              .findById(request.getParentId())
              .orElseThrow(
                  () -> new AppException(ErrorCode.INVALID_REQUEST, "Danh mục cha không tồn tại."));
      if (categoryRepository.existsByCategoryNameIgnoreCaseAndParent_CategoryId(
          categoryName, request.getParentId())) {
        throw new AppException(ErrorCode.CATEGORY_ALREADY_EXISTS);
      }
    } else {
      if (categoryRepository.existsByCategoryNameIgnoreCaseAndParentIsNull(categoryName)) {
        throw new AppException(ErrorCode.CATEGORY_ALREADY_EXISTS);
      }
    }

    String slug =
        (request.getSlug() != null && !request.getSlug().isBlank())
            ? toSlug(request.getSlug())
            : toSlug(categoryName);

    if (categoryRepository.existsBySlugIgnoreCase(slug)) {
      throw new AppException(ErrorCode.CATEGORY_SLUG_ALREADY_EXISTS);
    }

    Boolean isVisible = request.getIsVisible() != null ? request.getIsVisible() : true;

    Category category =
        Category.builder()
            .categoryName(categoryName)
            .parent(parent)
            .slug(slug)
            .description(request.getDescription())
            .variantSchema(request.getVariantSchema())
            .isActive(isVisible)
            .build();

    Category saved = categoryRepository.save(category);

    auditLogRepository.log(
        operator,
        "CREATE_CATEGORY",
        "Category",
        saved.getCategoryId(),
        null,
        saved.getCategoryName());
    CategoryResponse resp = categoryMapper.tocategoryResponse(saved);
    resp.setProductCount(0);
    resp.setEffectiveVariantSchema(ProductVariantHelper.resolveEffectiveVariantSchema(saved));
    return resp;
  }

  /** API 3.4: Cập nhật thông tin danh mục (STAFF / ADMIN) */
  @Transactional
  public CategoryResponse updateCategory(Long id, CategoryRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();

    Category category =
        categoryRepository
            .findById(id)
            .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

    if (request.getName() == null || request.getName().trim().isBlank()) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Tên danh mục không được để trống");
    }
    String categoryName = request.getName().trim();

    Category parent = null;
    if (request.getParentId() != null) {
      if (request.getParentId().equals(id)) {
        throw new AppException(ErrorCode.CATEGORY_CYCLE_DETECTED);
      }
      parent =
          categoryRepository
              .findById(request.getParentId())
              .orElseThrow(
                  () -> new AppException(ErrorCode.INVALID_REQUEST, "Danh mục cha không tồn tại."));

      // Chặn gán cha là chính nó hoặc con cháu của nó (phát hiện vòng lặp cây)
      Category current = parent;
      while (current != null) {
        if (current.getCategoryId().equals(id)) {
          throw new AppException(ErrorCode.CATEGORY_CYCLE_DETECTED);
        }
        current = current.getParent();
      }

      if (categoryRepository.existsByCategoryNameIgnoreCaseAndParent_CategoryIdAndCategoryIdNot(
          categoryName, request.getParentId(), id)) {
        throw new AppException(ErrorCode.CATEGORY_ALREADY_EXISTS);
      }
    } else {
      if (categoryRepository.existsByCategoryNameIgnoreCaseAndParentIsNullAndCategoryIdNot(
          categoryName, id)) {
        throw new AppException(ErrorCode.CATEGORY_ALREADY_EXISTS);
      }
    }

    String oldValue = category.getCategoryName();
    String slug =
        (request.getSlug() != null && !request.getSlug().isBlank())
            ? toSlug(request.getSlug())
            : toSlug(categoryName);

    if (categoryRepository.existsBySlugIgnoreCaseAndCategoryIdNot(slug, id)) {
      throw new AppException(ErrorCode.CATEGORY_SLUG_ALREADY_EXISTS);
    }

    category.setParent(parent);
    category.setCategoryName(categoryName);
    category.setSlug(slug);
    category.setDescription(request.getDescription());
    if (request.getIsVisible() != null) {
      category.setIsActive(request.getIsVisible());
    }
    if (request.getVariantSchema() != null) {
      category.setVariantSchema(request.getVariantSchema());
    }
    category.setUpdatedAt(LocalDateTime.now());

    Category updated = categoryRepository.save(category);

    auditLogRepository.log(
        operator, "UPDATE_CATEGORY", "Category", id, oldValue, updated.getCategoryName());

    int productCount = (int) productRepository.countByCategory_CategoryId(id);
    CategoryResponse resp = categoryMapper.tocategoryResponse(updated);
    resp.setProductCount(productCount);
    resp.setEffectiveVariantSchema(ProductVariantHelper.resolveEffectiveVariantSchema(updated));
    return resp;
  }

  @Transactional(readOnly = true)
  public List<VariantSchemaField> getCategoryVariantSchema(Long id) {
    Category cat =
        categoryRepository
            .findById(id)
            .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
    return ProductVariantHelper.resolveEffectiveVariantSchema(cat);
  }

  /** API 3.5: Xóa danh mục (ADMIN) */
  @Transactional
  public void deleteCategory(Long id) {
    User operator = securityHelper.authenticateAdmin();

    Category category =
        categoryRepository
            .findById(id)
            .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

    long childCategoriesCount = categoryRepository.countByParent_CategoryId(id);
    if (childCategoriesCount > 0) {
      log.warn("Không thể xóa danh mục {}: có {} danh mục con", id, childCategoriesCount);
      throw new AppException(
          ErrorCode.CATEGORY_HAS_CHILDREN,
          "Hệ thống chặn: Không thể xóa danh mục \""
              + category.getCategoryName()
              + "\" vì đang có "
              + childCategoriesCount
              + " danh mục con trực thuộc! Vui lòng xóa hoặc di chuyển các danh mục con trước.");
    }

    long childProductsCount = productRepository.countByCategory_CategoryId(id);
    if (childProductsCount > 0) {
      log.warn("Không thể xóa danh mục {}: có {} sản phẩm liên kết", id, childProductsCount);
      throw new AppException(
          ErrorCode.CATEGORY_HAS_PRODUCTS,
          "Hệ thống chặn hoàn toàn: Không thể xóa danh mục \""
              + category.getCategoryName()
              + "\" vì đang có "
              + childProductsCount
              + " sản phẩm liên kết! Vui lòng chuyển sản phẩm sang danh mục khác trước khi xóa.");
    }

    categoryRepository.delete(category);

    auditLogRepository.log(
        operator, "DELETE_CATEGORY", "Category", id, category.getCategoryName(), null);
  }

  // =========================================================================
  // BRANDS
  // =========================================================================

  /** API 3.6: Danh sách thương hiệu đối tác (Public, hỗ trợ includeHidden cho staff, tùy chọn categoryId) */
  @Transactional(readOnly = true)
  public List<BrandResponse> getBrands(boolean includeHidden) {
    return getBrands(includeHidden, null);
  }

  @Transactional(readOnly = true)
  public List<BrandResponse> getBrands(boolean includeHidden, Long categoryId) {
    boolean canSeeHidden = includeHidden && isStaffOrAdmin();

    List<Brand> brands = canSeeHidden ? brandRepository.findAll() : brandRepository.findAllActive();

    if (categoryId != null) {
      brands =
          brands.stream()
              .filter(
                  b ->
                      b.getCategories() != null
                          && b.getCategories().stream()
                              .anyMatch(c -> c.getCategoryId().equals(categoryId)))
              .toList();
    }

    Map<Long, Integer> productCountMap = getBrandProductCounts();

    return brands.stream()
        .map(
            b ->
                brandMapper.toBrandResponse(
                    b,
                    storageFileService.resolveAccessUrl(b.getLogoUrl()),
                    productCountMap.getOrDefault(b.getBrandId(), 0)))
        .toList();
  }

  /** API 3.7: Chi tiết thương hiệu và logo (Public, chặn ẩn với khách vãng lai) */
  @Transactional(readOnly = true)
  public BrandResponse getBrandById(Long id) {
    Brand brand =
        brandRepository.findById(id).orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));

    if (!Boolean.TRUE.equals(brand.getIsActive()) && !isStaffOrAdmin()) {
      throw new AppException(ErrorCode.BRAND_NOT_FOUND);
    }

    int totalProducts = (int) productRepository.countByBrand_BrandId(id);
    return brandMapper.toBrandResponse(
        brand, storageFileService.resolveAccessUrl(brand.getLogoUrl()), totalProducts);
  }

  /** API 3.8: Thêm mới thương hiệu đối tác (STAFF / ADMIN) */
  @Transactional
  public BrandResponse createBrand(BrandRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();

    if (request.getName() == null || request.getName().trim().isBlank()) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Tên thương hiệu không được để trống");
    }
    String brandName = request.getName().trim();

    if (brandRepository.existsByBrandNameIgnoreCase(brandName)) {
      throw new AppException(ErrorCode.BRAND_ALREADY_EXISTS);
    }

    String slug =
        (request.getSlug() != null && !request.getSlug().isBlank())
            ? toSlug(request.getSlug())
            : toSlug(brandName);

    if (brandRepository.existsBySlugIgnoreCase(slug)) {
      throw new AppException(ErrorCode.BRAND_SLUG_ALREADY_EXISTS);
    }

    Boolean isVisible = request.getIsVisible() != null ? request.getIsVisible() : true;

    String logoUrl = request.getLogoUrl();
    if (request.getLogoUploadId() != null && !request.getLogoUploadId().isBlank()) {
      logoUrl = storageFileService.reserveInputBrandLogo(request.getLogoUploadId(), null);
    } else if (logoUrl != null) {
      logoUrl = storageFileService.toCanonicalUrl(logoUrl);
    }

    Brand brand =
        Brand.builder()
            .brandName(brandName)
            .slug(slug)
            .logoUrl(logoUrl)
            .description(request.getDescription())
            .isActive(isVisible)
            .build();

    if (request.getCategoryIds() != null && !request.getCategoryIds().isEmpty()) {
      List<Category> categories = categoryRepository.findAllById(request.getCategoryIds());
      brand.setCategories(new HashSet<>(categories));
    }

    Brand saved = brandRepository.save(brand);

    auditLogRepository.log(
        operator, "CREATE_BRAND", "Brand", saved.getBrandId(), null, saved.getBrandName());

    return brandMapper.toBrandResponse(
        saved, storageFileService.resolveAccessUrl(saved.getLogoUrl()), 0);
  }

  /** API 3.9: Cập nhật thương hiệu và logo (STAFF / ADMIN) */
  @Transactional
  public BrandResponse updateBrand(Long id, BrandRequest request) {
    User operator = securityHelper.authenticateStaffOrAdmin();

    Brand brand =
        brandRepository.findById(id).orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));

    if (request.getName() == null || request.getName().trim().isBlank()) {
      throw new AppException(ErrorCode.INVALID_REQUEST, "Tên thương hiệu không được để trống");
    }
    String brandName = request.getName().trim();

    if (brandRepository.existsByBrandNameIgnoreCaseAndBrandIdNot(brandName, id)) {
      throw new AppException(ErrorCode.BRAND_ALREADY_EXISTS);
    }

    String oldValue = brand.getBrandName();
    String slug =
        (request.getSlug() != null && !request.getSlug().isBlank())
            ? toSlug(request.getSlug())
            : toSlug(brandName);

    if (brandRepository.existsBySlugIgnoreCaseAndBrandIdNot(slug, id)) {
      throw new AppException(ErrorCode.BRAND_SLUG_ALREADY_EXISTS);
    }

    brand.setBrandName(brandName);
    brand.setSlug(slug);

    if (request.getLogoUploadId() != null && !request.getLogoUploadId().isBlank()) {
      String canonicalLogoUrl =
          storageFileService.reserveInputBrandLogo(request.getLogoUploadId(), brand.getLogoUrl());
      if (canonicalLogoUrl != null) {
        brand.setLogoUrl(canonicalLogoUrl);
      }
    } else if (request.getLogoUrl() != null) {
      String canonicalLogoUrl = storageFileService.toCanonicalUrl(request.getLogoUrl());
      brand.setLogoUrl(canonicalLogoUrl);
    }

    brand.setDescription(request.getDescription());
    if (request.getIsVisible() != null) {
      brand.setIsActive(request.getIsVisible());
    }
    if (request.getCategoryIds() != null) {
      List<Category> categories = categoryRepository.findAllById(request.getCategoryIds());
      brand.setCategories(new HashSet<>(categories));
    }
    brand.setUpdatedAt(LocalDateTime.now());

    Brand updated = brandRepository.save(brand);

    auditLogRepository.log(operator, "UPDATE_BRAND", "Brand", id, oldValue, updated.getBrandName());

    int totalProducts = (int) productRepository.countByBrand_BrandId(id);
    return brandMapper.toBrandResponse(
        updated, storageFileService.resolveAccessUrl(updated.getLogoUrl()), totalProducts);
  }

  /** API 3.10: Xóa thương hiệu (ADMIN) */
  @Transactional
  public void deleteBrand(Long id) {
    User operator = securityHelper.authenticateAdmin();

    Brand brand =
        brandRepository.findById(id).orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));

    long productsCount = productRepository.countByBrand_BrandId(id);
    if (productsCount > 0) {
      log.warn("Không thể xóa thương hiệu {}: có {} sản phẩm liên kết", id, productsCount);
      throw new AppException(
          ErrorCode.BRAND_HAS_PRODUCTS,
          "Cảnh báo ràng buộc: Không thể xóa thương hiệu \""
              + brand.getBrandName()
              + "\" vì đang có "
              + productsCount
              + " sản phẩm thuộc hãng trên hệ thống! Hãy đổi hãng cho các sản phẩm trước hoặc chọn ẩn thương hiệu thay vì xóa.");
    }

    String oldLogoUrl = brand.getLogoUrl();
    brandRepository.delete(brand);

    storageFileService.deleteBrandLogoObjectAfterCommit(oldLogoUrl);

    auditLogRepository.log(operator, "DELETE_BRAND", "Brand", id, brand.getBrandName(), null);
  }

  /** API Xóa riêng Logo thương hiệu (STAFF / ADMIN) */
  @Transactional
  public void deleteBrandLogo(Long id) {
    User operator = securityHelper.authenticateStaffOrAdmin();

    Brand brand =
        brandRepository.findById(id).orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));

    String oldLogoUrl = brand.getLogoUrl();
    brand.setLogoUrl(null);
    brand.setUpdatedAt(LocalDateTime.now());
    brandRepository.save(brand);

    storageFileService.deleteBrandLogoObjectAfterCommit(oldLogoUrl);

    auditLogRepository.log(operator, "DELETE_BRAND_LOGO", "Brand", id, oldLogoUrl, null);
  }

  // =========================================================================
  // PRIVATE HELPERS
  // =========================================================================

  private boolean isStaffOrAdmin() {
    try {
      User user = securityHelper.getCurrentUser();
      return user.getRole() == Role.STAFF || user.getRole() == Role.ADMIN;
    } catch (Exception e) {
      return false;
    }
  }

  private Map<Long, Integer> getCategoryProductCounts() {
    Map<Long, Integer> countMap = new HashMap<>();
    List<Object[]> rows = productRepository.countProductsGroupedByCategory();
    if (rows != null) {
      for (Object[] row : rows) {
        if (row.length >= 2 && row[0] != null && row[1] != null) {
          Long catId = ((Number) row[0]).longValue();
          Integer count = ((Number) row[1]).intValue();
          countMap.put(catId, count);
        }
      }
    }
    return countMap;
  }

  private Map<Long, Integer> getBrandProductCounts() {
    Map<Long, Integer> countMap = new HashMap<>();
    List<Object[]> rows = productRepository.countProductsGroupedByBrand();
    if (rows != null) {
      for (Object[] row : rows) {
        if (row.length >= 2 && row[0] != null && row[1] != null) {
          Long brandId = ((Number) row[0]).longValue();
          Integer count = ((Number) row[1]).intValue();
          countMap.put(brandId, count);
        }
      }
    }
    return countMap;
  }

  public static String toSlug(String input) {
    return com.wedbackendservice.nextgen.core.util.TextUtil.toSlug(input);
  }
}
