package com.wedbackendservice.nextgen.module.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.wedbackendservice.nextgen.core.dto.session.UploadSessionData;
import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.module.inventory.entity.Inventory;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.service.MinioStorageService;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductDetailResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.CreateProductRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductRequest;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.AdminProductDetailResponse;
import com.wedbackendservice.nextgen.module.product.dto.portal.response.CreateProductResponse;
import com.wedbackendservice.nextgen.module.product.entity.Brand;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductImage;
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
import com.wedbackendservice.nextgen.module.user.enums.Role;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProductsServiceImageTest {

  @Mock private ProductRepository productRepository;
  @Mock private ProductVariantRepository productVariantRepository;
  @Mock private ProductImageRepository productImageRepository;
  @Mock private ProductSpecRepository productSpecRepository;
  @Mock private InventoryRepository inventoryRepository;
  @Mock private CategoryRepository categoryRepository;
  @Mock private BrandRepository brandRepository;
  @Mock private PromotionRepository promotionRepository;
  @Mock private PromotionVariantRepository promotionVariantRepository;
  @Mock private AuditLogRepository auditLogRepository;
  @Mock private OrderItemRepository orderItemRepository;
  @Mock private InventoryTransactionRepository inventoryTransactionRepository;
  @Mock private SecurityHelper securityHelper;
  @Mock private TokenRedisService tokenRedisService;
  @Mock private MinioStorageService minioStorageService;
  @Mock private ReviewRepository reviewRepository;

  @Spy
  private ProductVariantMapper productVariantMapper = Mappers.getMapper(ProductVariantMapper.class);

  @InjectMocks private ProductsService productsService;

  private Category category;
  private Brand brand;
  private User adminUser;

  @BeforeEach
  void setUp() {
    category = Category.builder().categoryId(1L).categoryName("Laptop").build();
    brand = Brand.builder().brandId(2L).brandName("Apple").build();
    adminUser = User.builder().userId(1L).role(Role.ADMIN).email("admin@nextgen.vn").build();
    lenient().when(securityHelper.authenticateStaffOrAdmin()).thenReturn(adminUser);
  }

  @Test
  @DisplayName(
      "createProduct resolves COMPLETED uploadId from Redis, saves MinIO metadata, and deletes session")
  void createProduct_withUploadId_success() {
    when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
    when(brandRepository.findById(2L)).thenReturn(Optional.of(brand));
    when(productVariantRepository.existsBySku("MBP-14")).thenReturn(false);
    lenient().when(securityHelper.getCurrentUser()).thenReturn(adminUser);

    UploadSessionData session =
        UploadSessionData.builder()
            .uploadId("up-1")
            .ownerId(1L)
            .bucket("products")
            .objectKey("temp/1/up-1-mbp.png")
            .originalFileName("mbp.png")
            .contentType("image/png")
            .actualSize(12345L)
            .etag("etag-1")
            .status(UploadSessionData.STATUS_COMPLETED)
            .build();
    when(tokenRedisService.getUploadSession("up-1")).thenReturn(session);
    when(minioStorageService.getFileUrl("products", "temp/1/up-1-mbp.png"))
        .thenReturn("http://localhost:9000/products/temp/1/up-1-mbp.png");

    when(productRepository.save(any(Product.class)))
        .thenAnswer(
            inv -> {
              Product p = inv.getArgument(0);
              p.setProductId(50L);
              return p;
            });
    when(productVariantRepository.save(any(ProductVariant.class)))
        .thenAnswer(
            inv -> {
              ProductVariant v = inv.getArgument(0);
              v.setVariantId(301L);
              return v;
            });
    when(inventoryRepository.save(any(Inventory.class)))
        .thenAnswer(
            inv -> {
              Inventory i = inv.getArgument(0);
              i.setInventoryId(401L);
              return i;
            });

    CreateProductRequest request =
        CreateProductRequest.builder()
            .categoryId(1L)
            .brandId(2L)
            .name("MacBook Pro 14")
            .images(
                List.of(
                    CreateProductRequest.ImageItemRequest.builder()
                        .uploadId("up-1")
                        .isPrimary(true)
                        .sortOrder(1)
                        .build()))
            .variants(
                List.of(
                    CreateProductRequest.VariantItemRequest.builder()
                        .sku("MBP-14")
                        .color("Space Black")
                        .listPrice(BigDecimal.valueOf(49990000))
                        .salePrice(BigDecimal.valueOf(45990000))
                        .initialOnHandQty(5)
                        .build()))
            .build();

    CreateProductResponse response = productsService.createProduct(request);

    assertThat(response.getProductId()).isEqualTo(50L);
    assertThat(response.getTotalImages()).isEqualTo(1);
    assertThat(response.getCreatedVariants()).hasSize(1);
    assertThat(response.getCreatedVariants().get(0).getListPrice())
        .isEqualByComparingTo(BigDecimal.valueOf(49990000));
    assertThat(response.getCreatedVariants().get(0).getSalePrice())
        .isEqualByComparingTo(BigDecimal.valueOf(45990000));

    ArgumentCaptor<ProductImage> imageCaptor = ArgumentCaptor.forClass(ProductImage.class);
    verify(productImageRepository).save(imageCaptor.capture());
    ProductImage savedImg = imageCaptor.getValue();
    assertThat(savedImg.getImageUrl())
        .isEqualTo("http://localhost:9000/products/temp/1/up-1-mbp.png");
    assertThat(savedImg.getBucket()).isEqualTo("products");
    assertThat(savedImg.getObjectKey()).isEqualTo("temp/1/up-1-mbp.png");
    assertThat(savedImg.getFileSize()).isEqualTo(12345L);

    verify(tokenRedisService).deleteUploadSession("up-1");
  }

  @Test
  @DisplayName("createProduct preserves legacy imageUrl behavior when uploadId is absent")
  void createProduct_legacyImageUrl_preserved() {
    when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
    when(brandRepository.findById(2L)).thenReturn(Optional.of(brand));
    when(productVariantRepository.existsBySku("LEGACY-1")).thenReturn(false);
    lenient().when(securityHelper.getCurrentUser()).thenReturn(adminUser);

    when(productRepository.save(any(Product.class)))
        .thenAnswer(
            inv -> {
              Product p = inv.getArgument(0);
              p.setProductId(51L);
              return p;
            });
    when(productVariantRepository.save(any(ProductVariant.class)))
        .thenAnswer(
            inv -> {
              ProductVariant v = inv.getArgument(0);
              v.setVariantId(302L);
              return v;
            });
    when(inventoryRepository.save(any(Inventory.class)))
        .thenAnswer(
            inv -> {
              Inventory i = inv.getArgument(0);
              i.setInventoryId(402L);
              return i;
            });

    CreateProductRequest request =
        CreateProductRequest.builder()
            .categoryId(1L)
            .brandId(2L)
            .name("Legacy Product")
            .images(
                List.of(
                    CreateProductRequest.ImageItemRequest.builder()
                        .imageUrl("https://cdn.nextgen.vn/products/legacy.png")
                        .isPrimary(true)
                        .build()))
            .variants(
                List.of(
                    CreateProductRequest.VariantItemRequest.builder()
                        .sku("LEGACY-1")
                        .listPrice(BigDecimal.valueOf(1000000))
                        .salePrice(BigDecimal.valueOf(900000))
                        .initialOnHandQty(1)
                        .build()))
            .build();

    CreateProductResponse response = productsService.createProduct(request);

    assertThat(response.getProductId()).isEqualTo(51L);
    ArgumentCaptor<ProductImage> imageCaptor = ArgumentCaptor.forClass(ProductImage.class);
    verify(productImageRepository).save(imageCaptor.capture());
    assertThat(imageCaptor.getValue().getImageUrl())
        .isEqualTo("https://cdn.nextgen.vn/products/legacy.png");
    assertThat(imageCaptor.getValue().getObjectKey()).isNull();
    verifyNoInteractions(minioStorageService);
    verifyNoInteractions(tokenRedisService);
  }

  @Test
  @DisplayName("createProduct rejects unconfirmed PENDING uploadId")
  void createProduct_pendingUploadId_throwsException() {
    when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
    when(brandRepository.findById(2L)).thenReturn(Optional.of(brand));
    when(productVariantRepository.existsBySku("MBP-14")).thenReturn(false);
    when(tokenRedisService.getUploadSession("up-pending"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("up-pending")
                .status(UploadSessionData.STATUS_PENDING)
                .build());

    CreateProductRequest request =
        CreateProductRequest.builder()
            .categoryId(1L)
            .brandId(2L)
            .name("MacBook Pro 14")
            .images(
                List.of(
                    CreateProductRequest.ImageItemRequest.builder()
                        .uploadId("up-pending")
                        .isPrimary(true)
                        .build()))
            .variants(
                List.of(
                    CreateProductRequest.VariantItemRequest.builder()
                        .sku("MBP-14")
                        .listPrice(BigDecimal.valueOf(49990000))
                        .salePrice(BigDecimal.valueOf(45990000))
                        .initialOnHandQty(5)
                        .build()))
            .build();

    assertThatThrownBy(() -> productsService.createProduct(request))
        .isInstanceOf(AppException.class)
        .extracting(e -> ((AppException) e).getErrorCode())
        .isEqualTo(ErrorCode.STORAGE_SESSION_INVALID);
  }

  @Test
  @DisplayName("updateProduct removes omitted MinIO image objects and consumes new uploadIds")
  void updateProduct_replacesAndDeletesRemovedMinioObjects() {
    Product product =
        Product.builder()
            .productId(50L)
            .productName("MacBook Pro")
            .thumbnailUrl("http://localhost:9000/products/50/old-removed.png")
            .build();

    ProductImage keptImg =
        ProductImage.builder()
            .imageId(10L)
            .product(product)
            .imageUrl("http://localhost:9000/products/50/kept.png")
            .bucket("products")
            .objectKey("50/kept.png")
            .isPrimary(false)
            .displayOrder(1)
            .build();
    ProductImage removedImg =
        ProductImage.builder()
            .imageId(11L)
            .product(product)
            .imageUrl("http://localhost:9000/products/50/old-removed.png")
            .bucket("products")
            .objectKey("50/old-removed.png")
            .isPrimary(true)
            .displayOrder(2)
            .build();

    when(productRepository.findById(50L)).thenReturn(Optional.of(product));
    when(productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(50L))
        .thenReturn(List.of(keptImg, removedImg));
    when(tokenRedisService.getUploadSession("up-new"))
        .thenReturn(
            UploadSessionData.builder()
                .uploadId("up-new")
                .ownerId(1L)
                .bucket("products")
                .objectKey("50/up-new-hero.png")
                .originalFileName("hero.png")
                .contentType("image/png")
                .actualSize(5000L)
                .etag("etag-new")
                .status(UploadSessionData.STATUS_COMPLETED)
                .build());
    when(minioStorageService.getFileUrl("products", "50/up-new-hero.png"))
        .thenReturn("http://localhost:9000/products/50/up-new-hero.png");
    lenient().when(securityHelper.getCurrentUser()).thenReturn(adminUser);
    when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

    UpdateProductRequest request =
        UpdateProductRequest.builder()
            .images(
                List.of(
                    UpdateProductRequest.UpdateImageItem.builder()
                        .imageId(10L)
                        .isPrimary(false)
                        .sortOrder(1)
                        .build(),
                    UpdateProductRequest.UpdateImageItem.builder()
                        .uploadId("up-new")
                        .isPrimary(true)
                        .sortOrder(2)
                        .build()))
            .build();

    productsService.updateProduct(50L, request);

    assertThat(product.getThumbnailUrl())
        .isEqualTo("http://localhost:9000/products/50/up-new-hero.png");
    verify(productImageRepository).deleteByProduct_ProductId(50L);
    verify(productImageRepository, times(2)).save(any(ProductImage.class));
    verify(tokenRedisService).deleteUploadSession("up-new");
    verify(minioStorageService).deleteObject("products", "50/old-removed.png");
    verify(minioStorageService, never()).deleteObject("products", "50/kept.png");
  }

  @Test
  @DisplayName(
      "deleteProductImage deletes DB row, promotes next primary image, and deletes MinIO object")
  void deleteProductImage_promotesNextPrimaryAndDeletesMinio() {
    Product product =
        Product.builder()
            .productId(50L)
            .productName("MacBook Pro")
            .thumbnailUrl("http://localhost:9000/products/50/img1.png")
            .build();
    ProductImage primaryImg =
        ProductImage.builder()
            .imageId(101L)
            .product(product)
            .imageUrl("http://localhost:9000/products/50/img1.png")
            .bucket("products")
            .objectKey("50/img1.png")
            .isPrimary(true)
            .displayOrder(1)
            .build();
    ProductImage secondImg =
        ProductImage.builder()
            .imageId(102L)
            .product(product)
            .imageUrl("http://localhost:9000/products/50/img2.png")
            .bucket("products")
            .objectKey("50/img2.png")
            .isPrimary(false)
            .displayOrder(2)
            .build();

    when(productRepository.findById(50L)).thenReturn(Optional.of(product));
    when(productImageRepository.findByImageIdAndProduct_ProductId(101L, 50L))
        .thenReturn(Optional.of(primaryImg));
    when(productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(50L))
        .thenReturn(List.of(secondImg));

    productsService.deleteProductImage(50L, 101L);

    verify(productImageRepository).delete(primaryImg);
    assertThat(secondImg.getIsPrimary()).isTrue();
    assertThat(product.getThumbnailUrl()).isEqualTo("http://localhost:9000/products/50/img2.png");
    verify(productImageRepository).save(secondImg);
    verify(productRepository).save(product);
    verify(minioStorageService).deleteObject("products", "50/img1.png");
  }

  @Test
  @DisplayName("getAdminProductDetail uses stored objectKey/bucket and falls back for legacy URLs")
  void getAdminProductDetail_returnsStoredAndLegacyImageMetadata() {
    Product product =
        Product.builder().productId(50L).productName("MacBook Pro").status("ACTIVE").build();
    ProductImage minioImg =
        ProductImage.builder()
            .imageId(1L)
            .product(product)
            .imageUrl("http://localhost:9000/products/50/uuid-mbp.png")
            .bucket("products")
            .objectKey("50/uuid-mbp.png")
            .isPrimary(true)
            .displayOrder(1)
            .build();
    ProductImage legacyImg =
        ProductImage.builder()
            .imageId(2L)
            .product(product)
            .imageUrl("https://cdn.nextgen.vn/products/legacy.png")
            .isPrimary(false)
            .displayOrder(2)
            .build();

    when(productRepository.findById(50L)).thenReturn(Optional.of(product));
    when(productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(50L))
        .thenReturn(List.of(minioImg, legacyImg));
    when(productSpecRepository.findByProduct_ProductIdOrderBySortOrderAsc(50L))
        .thenReturn(List.of());
    when(productVariantRepository.findByProduct_ProductId(50L)).thenReturn(List.of());

    AdminProductDetailResponse detail = productsService.getAdminProductDetail(50L);

    assertThat(detail.getImages()).hasSize(2);
    assertThat(detail.getImages().get(0).getObjectKey()).isEqualTo("50/uuid-mbp.png");
    assertThat(detail.getImages().get(0).getBucket()).isEqualTo("products");
    assertThat(detail.getImages().get(1).getObjectKey()).isEqualTo("legacy.png");
    assertThat(detail.getImages().get(1).getBucket()).isEqualTo("products");
  }

  @Test
  @DisplayName(
      "createProduct rejects base64 data URI imageUrl with INVALID_REQUEST instead of failing at DB")
  void createProduct_base64DataUri_throwsInvalidRequest() {
    when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
    when(brandRepository.findById(2L)).thenReturn(Optional.of(brand));
    when(productVariantRepository.existsBySku("BASE64-1")).thenReturn(false);

    CreateProductRequest request =
        CreateProductRequest.builder()
            .categoryId(1L)
            .brandId(2L)
            .name("Base64 Reject Product")
            .images(
                List.of(
                    CreateProductRequest.ImageItemRequest.builder()
                        .imageUrl("data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==")
                        .isPrimary(true)
                        .build()))
            .variants(
                List.of(
                    CreateProductRequest.VariantItemRequest.builder()
                        .sku("BASE64-1")
                        .listPrice(BigDecimal.valueOf(1000000))
                        .initialOnHandQty(1)
                        .build()))
            .build();

    assertThatThrownBy(() -> productsService.createProduct(request))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.INVALID_REQUEST);

    verify(productRepository, never()).save(any());
  }

  @Test
  @DisplayName("getProductDetail and getAdminProductDetail return saved variant imageUrl")
  void productDetails_returnVariantImageUrl() {
    Product product =
        Product.builder()
            .productId(55L)
            .productName("iPhone 16 Pro")
            .status("ACTIVE")
            .thumbnailUrl("http://localhost:9000/products/55/main.png")
            .build();
    ProductVariant variant =
        ProductVariant.builder()
            .variantId(550L)
            .product(product)
            .sku("IP16P-TITAN")
            .color("Titan")
            .price(BigDecimal.valueOf(28990000))
            .compareAtPrice(BigDecimal.valueOf(29990000))
            .imageUrl("http://localhost:9000/products/temp/1/var-titan.png")
            .status("ACTIVE")
            .build();

    when(productRepository.findById(55L)).thenReturn(Optional.of(product));
    when(productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(55L))
        .thenReturn(List.of());
    when(productSpecRepository.findByProduct_ProductIdOrderBySortOrderAsc(55L))
        .thenReturn(List.of());
    when(productVariantRepository.findByProduct_ProductId(55L)).thenReturn(List.of(variant));
    when(inventoryRepository.findByVariant_VariantIdIn(List.of(550L))).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(any())).thenReturn(List.of());

    AdminProductDetailResponse adminDetail = productsService.getAdminProductDetail(55L);
    ProductDetailResponse clientDetail = productsService.getProductDetail(55L);

    assertThat(adminDetail.getVariants()).hasSize(1);
    assertThat(adminDetail.getVariants().get(0).getImageUrl())
        .isEqualTo("http://localhost:9000/products/temp/1/var-titan.png");
    assertThat(clientDetail.getVariants()).hasSize(1);
    assertThat(clientDetail.getVariants().get(0).getImageUrl())
        .isEqualTo("http://localhost:9000/products/temp/1/var-titan.png");
  }

  @Test
  @DisplayName("updateProductStatus rejects LOCKED user before mutating DB")
  void updateProductStatus_lockedStaff_throwsUserLocked() {
    when(securityHelper.authenticateStaffOrAdmin())
        .thenThrow(new AppException(ErrorCode.USER_LOCKED, ErrorCode.USER_LOCKED.getMessage(), "Vi phạm"));

    com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductStatusRequest req =
        new com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductStatusRequest();
    req.setStatus("INACTIVE");

    assertThatThrownBy(() -> productsService.updateProductStatus(50L, req))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.USER_LOCKED);

    verify(productRepository, never()).findById(any());
    verify(productRepository, never()).save(any());
  }

  @Test
  @DisplayName("createProduct rejects variant when salePrice is greater than listPrice")
  void createProduct_salePriceExceedsListPrice_throwsInvalidRequest() {
    when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
    when(brandRepository.findById(2L)).thenReturn(Optional.of(brand));
    when(productVariantRepository.existsBySku("PRICE-ERR-1")).thenReturn(false);

    CreateProductRequest request =
        CreateProductRequest.builder()
            .categoryId(1L)
            .brandId(2L)
            .name("Price Validation Product")
            .variants(
                List.of(
                    CreateProductRequest.VariantItemRequest.builder()
                        .sku("PRICE-ERR-1")
                        .listPrice(BigDecimal.valueOf(20000000))
                        .salePrice(BigDecimal.valueOf(25000000))
                        .initialOnHandQty(5)
                        .build()))
            .build();

    assertThatThrownBy(() -> productsService.createProduct(request))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.INVALID_REQUEST);

    verify(productRepository, never()).save(any());
  }

  @Test
  @DisplayName("updateVariant rejects when salePrice is greater than listPrice")
  void updateVariant_salePriceExceedsListPrice_throwsInvalidRequest() {
    Product product =
        Product.builder().productId(50L).productName("MacBook Pro").status("ACTIVE").build();
    ProductVariant variant =
        ProductVariant.builder()
            .variantId(500L)
            .product(product)
            .sku("MBP-14")
            .price(BigDecimal.valueOf(40000000))
            .compareAtPrice(BigDecimal.valueOf(45000000))
            .status("ACTIVE")
            .build();

    when(productVariantRepository.findById(500L)).thenReturn(Optional.of(variant));

    com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateVariantRequest req =
        com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateVariantRequest.builder()
            .listPrice(BigDecimal.valueOf(40000000))
            .salePrice(BigDecimal.valueOf(42000000))
            .build();

    assertThatThrownBy(() -> productsService.updateVariant(500L, req))
        .isInstanceOf(AppException.class)
        .extracting("errorCode")
        .isEqualTo(ErrorCode.INVALID_REQUEST);

    verify(productVariantRepository, never()).save(any());
  }

  @Test
  @DisplayName("updateProductStatus preserves individual variant statuses unless reactivateAllVariants is true")
  void updateProductStatus_preservesVariantStatuses() {
    Product product =
        Product.builder().productId(60L).productName("iPhone 16").status("INACTIVE").build();
    ProductVariant activeVar =
        ProductVariant.builder().variantId(601L).product(product).sku("IP16-128").status("ACTIVE").build();
    ProductVariant pausedVar =
        ProductVariant.builder().variantId(602L).product(product).sku("IP16-256").status("INACTIVE").build();

    when(productRepository.findById(60L)).thenReturn(Optional.of(product));
    when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

    com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductStatusRequest req =
        com.wedbackendservice.nextgen.module.product.dto.portal.request.UpdateProductStatusRequest.builder()
            .status("ACTIVE")
            .build();

    productsService.updateProductStatus(60L, req);

    assertThat(product.getStatus()).isEqualTo("ACTIVE");
    assertThat(activeVar.getStatus()).isEqualTo("ACTIVE");
    assertThat(pausedVar.getStatus()).isEqualTo("INACTIVE");
    verify(productVariantRepository, never()).saveAll(any());

    when(productVariantRepository.findByProduct_ProductId(60L)).thenReturn(List.of(activeVar, pausedVar));
    req.setReactivateAllVariants(true);
    productsService.updateProductStatus(60L, req);
    assertThat(pausedVar.getStatus()).isEqualTo("ACTIVE");
    verify(productVariantRepository).saveAll(any());
  }

  @Test
  @DisplayName("createVariant returns both listPrice and salePrice and updates product basePrice using salePrice")
  void createVariant_returnsListAndSalePrice_andUpdatesBasePriceUsingSalePrice() {
    Category activeCat = Category.builder().categoryId(1L).categoryName("Laptop").isActive(true).build();
    Product product =
        Product.builder()
            .productId(70L)
            .productName("MacBook Air M3")
            .category(activeCat)
            .basePrice(BigDecimal.valueOf(28_000_000))
            .status("ACTIVE")
            .build();
    when(productRepository.findById(70L)).thenReturn(Optional.of(product));
    when(productVariantRepository.existsBySku("MBA-M3-256")).thenReturn(false);
    when(productVariantRepository.findByProduct_ProductId(70L)).thenReturn(List.of());
    when(productVariantRepository.save(any(ProductVariant.class)))
        .thenAnswer(
            inv -> {
              ProductVariant v = inv.getArgument(0);
              v.setVariantId(701L);
              return v;
            });
    when(inventoryRepository.save(any(Inventory.class)))
        .thenAnswer(
            inv -> {
              Inventory i = inv.getArgument(0);
              i.setInventoryId(702L);
              return i;
            });

    var req =
        com.wedbackendservice.nextgen.module.product.dto.portal.request.CreateVariantRequest.builder()
            .sku("MBA-M3-256")
            .color("Starlight")
            .listPrice(BigDecimal.valueOf(32_000_000))
            .salePrice(BigDecimal.valueOf(26_500_000))
            .initialOnHandQty(10)
            .minThreshold(3)
            .build();

    var created = productsService.createVariant(70L, req);

    assertThat(created.getListPrice()).isEqualByComparingTo(BigDecimal.valueOf(32_000_000));
    assertThat(created.getSalePrice()).isEqualByComparingTo(BigDecimal.valueOf(26_500_000));
    assertThat(product.getBasePrice()).isEqualByComparingTo(BigDecimal.valueOf(26_500_000));
    verify(productRepository).save(product);
  }

  @Test
  @DisplayName("compareProducts populates variantSchema on rootCategory without breaking CategorySummary")
  void compareProducts_populatesVariantSchemaOnRootCategory() throws Exception {
    var schema =
        List.of(
            com.wedbackendservice.nextgen.module.product.dto.client.response.VariantSchemaField
                .builder()
                .key("color")
                .label("Màu sắc")
                .required(true)
                .storage("COLUMN")
                .build());
    Category rootCat =
        Category.builder()
            .categoryId(10L)
            .categoryName("Điện thoại")
            .isActive(true)
            .variantSchema(schema)
            .build();
    Category childCat =
        Category.builder()
            .categoryId(11L)
            .categoryName("iPhone")
            .parent(rootCat)
            .isActive(true)
            .build();
    Product p1 =
        Product.builder()
            .productId(101L)
            .productName("iPhone 16")
            .category(childCat)
            .brand(brand)
            .status("ACTIVE")
            .build();
    Product p2 =
        Product.builder()
            .productId(102L)
            .productName("iPhone 16 Pro")
            .category(childCat)
            .brand(brand)
            .status("ACTIVE")
            .build();

    when(productRepository.findById(101L)).thenReturn(Optional.of(p1));
    when(productRepository.findById(102L)).thenReturn(Optional.of(p2));
    when(productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(any()))
        .thenReturn(List.of());
    when(productSpecRepository.findByProduct_ProductIdOrderBySortOrderAsc(any()))
        .thenReturn(List.of());
    when(productVariantRepository.findByProduct_ProductId(any())).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(any())).thenReturn(List.of());
    when(orderItemRepository.countSoldByProductIds(any())).thenReturn(List.of());

    var compareRes = productsService.compareProducts(List.of(101L, 102L));

    assertThat(compareRes.getRootCategory()).isNotNull();
    assertThat(compareRes.getRootCategory().getCategoryId()).isEqualTo(10L);
    assertThat(compareRes.getRootCategory().getVariantSchema()).hasSize(1);
    assertThat(compareRes.getRootCategory().getVariantSchema().get(0).getKey()).isEqualTo("color");

    // Product detail category summary leaves variantSchema omitted (null -> excluded from JSON)
    var detailCategory = compareRes.getProducts().get(0).getCategory();
    assertThat(detailCategory.getVariantSchema()).isNull();
    String summaryJson = new tools.jackson.databind.ObjectMapper().writeValueAsString(detailCategory);
    assertThat(summaryJson).doesNotContain("variantSchema");
  }
}
