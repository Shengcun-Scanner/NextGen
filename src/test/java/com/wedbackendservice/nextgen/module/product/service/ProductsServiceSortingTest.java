package com.wedbackendservice.nextgen.module.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wedbackendservice.nextgen.core.security.SecurityHelper;
import com.wedbackendservice.nextgen.core.security.TokenRedisService;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryRepository;
import com.wedbackendservice.nextgen.module.inventory.repository.InventoryTransactionRepository;
import com.wedbackendservice.nextgen.module.notification.repository.AuditLogRepository;
import com.wedbackendservice.nextgen.module.notification.service.MinioStorageService;
import com.wedbackendservice.nextgen.module.order.repository.OrderItemRepository;
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductListResponse;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import com.wedbackendservice.nextgen.module.product.entity.Product;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import com.wedbackendservice.nextgen.module.product.mapper.ProductVariantMapper;
import com.wedbackendservice.nextgen.module.product.repository.BrandRepository;
import com.wedbackendservice.nextgen.module.product.repository.CategoryRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductImageRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductSpecRepository;
import com.wedbackendservice.nextgen.module.product.repository.ProductVariantRepository;
import com.wedbackendservice.nextgen.module.product.repository.ReviewRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class ProductsServiceSortingTest {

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
  @Mock private ReviewRepository reviewRepository;
  @Mock private InventoryTransactionRepository inventoryTransactionRepository;
  @Mock private SecurityHelper securityHelper;
  @Mock private TokenRedisService tokenRedisService;
  @Mock private MinioStorageService minioStorageService;

  @Spy
  private ProductVariantMapper productVariantMapper = Mappers.getMapper(ProductVariantMapper.class);

  @InjectMocks private ProductsService productsService;

  private Product p1;
  private Product p2;
  private Product p3;

  @BeforeEach
  void setUp() {
    Category root = Category.builder().categoryId(1L).categoryName("Điện thoại").isActive(true).build();
    when(categoryRepository.findAll()).thenReturn(List.of(root));

    LocalDateTime baseTime = LocalDateTime.of(2026, 1, 1, 10, 0);
    p1 = Product.builder().productId(1L).productName("Phone A").category(root).status("ACTIVE").createdAt(baseTime).build();
    p2 = Product.builder().productId(2L).productName("Phone B").category(root).status("ACTIVE").createdAt(baseTime.plusDays(2)).build();
    p3 = Product.builder().productId(3L).productName("Phone C").category(root).status("ACTIVE").createdAt(baseTime.plusDays(1)).build();
  }

  @Test
  @SuppressWarnings("unchecked")
  void getProducts_sortsByBestSellerWithCreatedAtTieBreakerAndSlicesPage() {
    when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(p1, p2, p3));
    when(orderItemRepository.countSoldByProductIds(anyCollection()))
        .thenReturn(
            List.of(
                new Object[] {1L, 10},
                new Object[] {2L, 5},
                new Object[] {3L, 10}));
    when(productVariantRepository.findByProduct_ProductIdInAndStatus(anyCollection(), any()))
        .thenReturn(List.of());
    when(productImageRepository.findByProduct_ProductIdIn(anyCollection())).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(anyCollection())).thenReturn(List.of());

    ProductListResponse page1 =
        productsService.getProducts(1, 2, null, null, null, null, null, null, null, "best_seller");

    assertThat(page1.getItems()).extracting("productId").containsExactly(3L, 1L);
    assertThat(page1.getPagination().getTotalItems()).isEqualTo(3L);
    assertThat(page1.getPagination().getTotalPages()).isEqualTo(2);

    ProductListResponse page2 =
        productsService.getProducts(2, 2, null, null, null, null, null, null, null, "bestSeller");
    assertThat(page2.getItems()).extracting("productId").containsExactly(2L);
  }

  @Test
  @SuppressWarnings("unchecked")
  void getProducts_sortsByDiscountDescUsingMaxVariantDiscountPercent() {
    when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(p1, p2, p3));
    ProductVariant v1 =
        ProductVariant.builder()
            .variantId(101L)
            .product(p1)
            .price(BigDecimal.valueOf(9_000_000))
            .compareAtPrice(BigDecimal.valueOf(10_000_000)) // 10%
            .status("ACTIVE")
            .build();
    ProductVariant v2 =
        ProductVariant.builder()
            .variantId(102L)
            .product(p2)
            .price(BigDecimal.valueOf(7_000_000))
            .compareAtPrice(BigDecimal.valueOf(10_000_000)) // 30%
            .status("ACTIVE")
            .build();
    ProductVariant v3 =
        ProductVariant.builder()
            .variantId(103L)
            .product(p3)
            .price(BigDecimal.valueOf(8_000_000))
            .compareAtPrice(BigDecimal.valueOf(10_000_000)) // 20%
            .status("ACTIVE")
            .build();

    when(productVariantRepository.findByProduct_ProductIdInAndStatus(anyCollection(), any()))
        .thenReturn(List.of(v1, v2, v3));
    when(productImageRepository.findByProduct_ProductIdIn(anyCollection())).thenReturn(List.of());
    when(inventoryRepository.findByVariant_VariantIdIn(anyCollection())).thenReturn(List.of());
    when(orderItemRepository.countSoldByProductIds(anyCollection())).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(anyCollection())).thenReturn(List.of());

    ProductListResponse res =
        productsService.getProducts(1, 10, null, null, null, null, null, null, null, "discount_desc");

    assertThat(res.getItems()).extracting("productId").containsExactly(2L, 3L, 1L);
  }

  @Test
  @SuppressWarnings("unchecked")
  void getProducts_sortsByRatingDescWithCreatedAtTieBreaker() {
    when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(p1, p2, p3));
    when(reviewRepository.findRatingStatsByProductIds(anyCollection()))
        .thenReturn(
            List.of(
                new Object[] {1L, 3L, 4.5},
                new Object[] {2L, 1L, 4.5},
                new Object[] {3L, 2L, 4.9}));
    when(productVariantRepository.findByProduct_ProductIdInAndStatus(anyCollection(), any()))
        .thenReturn(List.of());
    when(productImageRepository.findByProduct_ProductIdIn(anyCollection())).thenReturn(List.of());
    when(orderItemRepository.countSoldByProductIds(anyCollection())).thenReturn(List.of());

    ProductListResponse res =
        productsService.getProducts(1, 10, null, null, null, null, null, null, null, "rating_desc");

    assertThat(res.getItems()).extracting("productId").containsExactly(3L, 2L, 1L);
  }

  @Test
  @SuppressWarnings("unchecked")
  void getProducts_keepsPageableDbSortForNewest() {
    when(productRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of(p2)));
    when(productVariantRepository.findByProduct_ProductIdInAndStatus(anyCollection(), any()))
        .thenReturn(List.of());
    when(productImageRepository.findByProduct_ProductIdIn(anyCollection())).thenReturn(List.of());
    when(orderItemRepository.countSoldByProductIds(anyCollection())).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(anyCollection())).thenReturn(List.of());

    ProductListResponse res =
        productsService.getProducts(1, 10, null, null, null, null, null, null, null, "newest");

    assertThat(res.getItems()).extracting("productId").containsExactly(2L);
    verify(productRepository).findAll(any(Specification.class), any(Pageable.class));
  }
}
