package com.wedbackendservice.nextgen.module.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.wedbackendservice.nextgen.module.product.dto.client.response.ProductFeaturedResponse;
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
import com.wedbackendservice.nextgen.module.voucher.entity.Promotion;
import com.wedbackendservice.nextgen.module.voucher.entity.PromotionVariant;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionRepository;
import com.wedbackendservice.nextgen.module.voucher.repository.PromotionVariantRepository;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class ProductsServiceCatalogPromoTest {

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

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void getProducts_priceFilterIncludesActiveFlashSaleSubquery() {
    Category rootCat = Category.builder().categoryId(1L).categoryName("Phone").isActive(true).build();
    when(categoryRepository.findAll()).thenReturn(List.of(rootCat));
    when(productRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of()));

    productsService.getProducts(
        1, 10, null, null, null, BigDecimal.valueOf(1_000_000), BigDecimal.valueOf(5_000_000), null, null, null);

    ArgumentCaptor<Specification<Product>> specCaptor = ArgumentCaptor.forClass(Specification.class);
    verify(productRepository).findAll(specCaptor.capture(), any(Pageable.class));

    Root<Product> root = mock(Root.class);
    CriteriaQuery<?> query = mock(CriteriaQuery.class);
    CriteriaBuilder cb = mock(CriteriaBuilder.class);
    Subquery<Long> variantSub = mock(Subquery.class);
    Subquery<Long> promoSub = mock(Subquery.class);
    Root<ProductVariant> variantRoot = mock(Root.class);
    Root<PromotionVariant> pvRoot = mock(Root.class);
    Join promoJoin = mock(Join.class);
    Path path = mock(Path.class);
    Predicate pred = mock(Predicate.class);

    Join categoryJoin = mock(Join.class);
    Join parentCategoryJoin = mock(Join.class);
    when(root.join(any(String.class), any(jakarta.persistence.criteria.JoinType.class)))
        .thenReturn(categoryJoin);
    lenient()
        .when(categoryJoin.join(any(String.class), any(jakarta.persistence.criteria.JoinType.class)))
        .thenReturn(parentCategoryJoin);
    lenient().when(categoryJoin.get(any(String.class))).thenReturn(path);
    lenient().when(parentCategoryJoin.get(any(String.class))).thenReturn(path);
    when(query.subquery(Long.class)).thenReturn(variantSub, promoSub);
    when(variantSub.from(ProductVariant.class)).thenReturn(variantRoot);
    when(promoSub.from(PromotionVariant.class)).thenReturn(pvRoot);
    when(pvRoot.join("promotion")).thenReturn(promoJoin);

    lenient().when(root.get(any(String.class))).thenReturn(path);
    lenient().when(variantRoot.get(any(String.class))).thenReturn(path);
    lenient().when(pvRoot.get(any(String.class))).thenReturn(path);
    lenient().when(promoJoin.get(any(String.class))).thenReturn(path);
    lenient().when(path.get(any(String.class))).thenReturn(path);
    lenient().when(path.in(any(Object[].class))).thenReturn(pred);
    lenient().when(path.in(anyCollection())).thenReturn(pred);
    lenient().when(cb.upper(any())).thenReturn(path);
    lenient().when(cb.equal(any(), any())).thenReturn(pred);
    lenient().when(cb.isTrue(any())).thenReturn(pred);
    lenient().when(cb.isNull(any())).thenReturn(pred);
    lenient().when(cb.isNotNull(any())).thenReturn(pred);
    lenient().when(cb.not(any())).thenReturn(pred);
    lenient().when(cb.greaterThanOrEqualTo(any(), any(Comparable.class))).thenReturn(pred);
    lenient().when(cb.lessThanOrEqualTo(any(), any(Comparable.class))).thenReturn(pred);
    lenient().when(cb.exists(any())).thenReturn(pred);
    lenient().when(cb.and(any(Predicate[].class))).thenReturn(pred);
    lenient().when(cb.or(any(Predicate.class), any(Predicate.class))).thenReturn(pred);
    lenient().when(variantSub.select(any())).thenReturn(variantSub);
    lenient().when(variantSub.where(any(Predicate[].class))).thenReturn(variantSub);
    lenient().when(promoSub.select(any())).thenReturn(promoSub);
    lenient().when(promoSub.where(any(Predicate[].class))).thenReturn(promoSub);

    specCaptor.getValue().toPredicate(root, query, cb);

    verify(promoSub).from(PromotionVariant.class);
    verify(pvRoot).join("promotion");
  }

  @Test
  void getFeaturedProducts_handlesNullPromoPriceAndUsesIsoEndAtAndAllVariantsInBestSeller() {
    Category cat = Category.builder().categoryId(1L).categoryName("Phone").isActive(true).build();
    Product prod =
        Product.builder()
            .productId(10L)
            .productName("Phone X")
            .category(cat)
            .status("ACTIVE")
            .basePrice(BigDecimal.valueOf(10_000_000))
            .build();
    ProductVariant v1 =
        ProductVariant.builder()
            .variantId(101L)
            .product(prod)
            .status("ACTIVE")
            .price(BigDecimal.valueOf(10_000_000))
            .build();
    ProductVariant v2 =
        ProductVariant.builder()
            .variantId(102L)
            .product(prod)
            .status("ACTIVE")
            .compareAtPrice(BigDecimal.valueOf(12_000_000))
            .price(BigDecimal.valueOf(11_000_000))
            .build();
    LocalDateTime endAt = LocalDateTime.of(2026, 12, 31, 23, 59, 0);
    Promotion promo =
        Promotion.builder().promotionId(5L).promotionName("Mega Sale").endDate(endAt).build();

    PromotionVariant nullPv =
        PromotionVariant.builder().promoVariantId(1L).promotion(promo).variant(v1).build();
    PromotionVariant validPv =
        PromotionVariant.builder()
            .promoVariantId(2L)
            .promotion(promo)
            .variant(v2)
            .promotionalPrice(BigDecimal.valueOf(9_000_000))
            .build();

    when(promotionRepository.findActivePromotions(any())).thenReturn(List.of(promo));
    when(promotionVariantRepository.findByPromotionIdInWithVariantAndProduct(List.of(5L)))
        .thenReturn(List.of(nullPv, validPv));
    when(inventoryRepository.findByVariant_VariantIdIn(anyCollection())).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(anyCollection())).thenReturn(List.of());

    List<ProductFeaturedResponse> flash = productsService.getFeaturedProducts("FLASH_SALE", 8);
    assertThat(flash).hasSize(1);
    assertThat(flash.get(0).getSalePrice()).isEqualByComparingTo(BigDecimal.valueOf(9_000_000));
    assertThat(flash.get(0).getPromotion().getEndAt())
        .isEqualTo(DateTimeUtil.formatIsoInstant(endAt));

    // BEST_SELLER checks all variants for stock & flash sale
    when(categoryRepository.findAll()).thenReturn(List.of(cat));
    when(productRepository.findBestSellingProductIds(anyCollection(), any()))
        .thenReturn(List.<Object[]>of(new Object[] {10L, 50L}));
    when(productRepository.findByStatusAndCategory_CategoryIdInOrderByCreatedAtDesc(
            any(), anyCollection(), any()))
        .thenReturn(List.of());
    when(productRepository.findAllById(anyCollection())).thenReturn(List.of(prod));
    when(productVariantRepository.findByProduct_ProductIdInAndStatus(List.of(10L), "ACTIVE"))
        .thenReturn(List.of(v1, v2));
    when(promotionVariantRepository.findActivePromotionsForVariantIds(
            anyCollection(), any(LocalDateTime.class)))
        .thenReturn(List.of(validPv));
    when(inventoryRepository.findByVariant_VariantIdIn(anyCollection()))
        .thenReturn(List.of(Inventory.builder().variant(v2).quantity(3).build()));

    List<ProductFeaturedResponse> bestSeller = productsService.getFeaturedProducts("BEST_SELLER", 8);
    assertThat(bestSeller).hasSize(1);
    assertThat(bestSeller.get(0).getInStock()).isTrue();
    assertThat(bestSeller.get(0).getOriginalPrice())
        .isEqualByComparingTo(BigDecimal.valueOf(12_000_000));
    assertThat(bestSeller.get(0).getSalePrice()).isEqualByComparingTo(BigDecimal.valueOf(9_000_000));
    assertThat(bestSeller.get(0).getPromotion().getEndAt())
        .isEqualTo(DateTimeUtil.formatIsoInstant(endAt));
  }

  @Test
  void compareProducts_appliesActiveFlashSalePriceToVariants() {
    Category cat = Category.builder().categoryId(1L).categoryName("Phone").isActive(true).build();
    Product prod =
        Product.builder().productId(10L).productName("Phone X").category(cat).status("ACTIVE").build();
    ProductVariant v1 =
        ProductVariant.builder()
            .variantId(101L)
            .product(prod)
            .status("ACTIVE")
            .compareAtPrice(BigDecimal.valueOf(12_000_000))
            .price(BigDecimal.valueOf(10_000_000))
            .build();
    PromotionVariant activePv =
        PromotionVariant.builder()
            .variant(v1)
            .promotionalPrice(BigDecimal.valueOf(8_500_000))
            .build();

    when(productRepository.findById(10L)).thenReturn(Optional.of(prod));
    when(productImageRepository.findByProduct_ProductIdOrderByDisplayOrderAsc(10L))
        .thenReturn(List.of());
    when(productSpecRepository.findByProduct_ProductIdOrderBySortOrderAsc(10L))
        .thenReturn(List.of());
    when(productVariantRepository.findByProduct_ProductId(10L)).thenReturn(List.of(v1));
    when(inventoryRepository.findByVariant_VariantIdIn(List.of(101L))).thenReturn(List.of());
    when(promotionVariantRepository.findActivePromotionsForVariantIds(
            eq(List.of(101L)), any(LocalDateTime.class)))
        .thenReturn(List.of(activePv));
    when(orderItemRepository.countSoldByProductIds(anyCollection())).thenReturn(List.of());
    when(reviewRepository.findRatingStatsByProductIds(anyCollection())).thenReturn(List.of());

    ProductCompareResponse compare = productsService.compareProducts(List.of(10L));
    assertThat(compare.getProducts()).hasSize(1);
    var variantDto = compare.getProducts().get(0).getVariants().get(0);
    assertThat(variantDto.getSalePrice()).isEqualByComparingTo(BigDecimal.valueOf(8_500_000));
    assertThat(variantDto.getPrice()).isEqualByComparingTo(BigDecimal.valueOf(8_500_000));
    assertThat(variantDto.getListPrice()).isEqualByComparingTo(BigDecimal.valueOf(12_000_000));
  }

  private static <T> T eq(T value) {
    return org.mockito.ArgumentMatchers.eq(value);
  }
}
