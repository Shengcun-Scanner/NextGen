package com.wedbackendservice.nextgen.module.product.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wedbackendservice.nextgen.module.product.entity.Category;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProductSmartSearchParserTest {

  private final List<Category> categories =
      List.of(
          Category.builder().categoryId(1L).categoryName("Điện thoại").isActive(true).build(),
          Category.builder().categoryId(2L).categoryName("Máy tính bảng").isActive(true).build(),
          Category.builder().categoryId(3L).categoryName("Laptop").isActive(true).build(),
          Category.builder().categoryId(4L).categoryName("Phụ kiện").isActive(true).build());

  @Test
  void parseSmartSearch_parsesAroundPriceRangeAndStripsPhrase() {
    ProductSmartSearchParser.SmartSearchIntent intent =
        ProductSmartSearchParser.parseSmartSearch("điện thoại tầm 15 triệu", categories);

    assertThat(intent.detectedCategoryId()).isEqualTo(1L);
    assertThat(intent.detectedMinPrice()).isEqualByComparingTo(BigDecimal.valueOf(12_000_000));
    assertThat(intent.detectedMaxPrice()).isEqualByComparingTo(BigDecimal.valueOf(18_000_000));
    assertThat(intent.coreTokens()).isEmpty();
  }

  @Test
  void parseSmartSearch_clampsAroundPriceLowerBoundToZero() {
    ProductSmartSearchParser.SmartSearchIntent intent =
        ProductSmartSearchParser.parseSmartSearch("tai nghe khoảng 2 củ", categories);

    assertThat(intent.detectedCategoryId()).isEqualTo(4L);
    assertThat(intent.detectedMinPrice()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(intent.detectedMaxPrice()).isEqualByComparingTo(BigDecimal.valueOf(5_000_000));
    assertThat(intent.coreTokens()).containsExactly("tai", "nghe");

    ProductSmartSearchParser.SmartSearchIntent accessoryIntent =
        ProductSmartSearchParser.parseSmartSearch("phụ kiện quanh 2.5tr", categories);
    assertThat(accessoryIntent.detectedCategoryId()).isEqualTo(4L);
    assertThat(accessoryIntent.detectedMinPrice()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(accessoryIntent.detectedMaxPrice())
        .isEqualByComparingTo(BigDecimal.valueOf(5_500_000));
    assertThat(accessoryIntent.coreTokens()).isEmpty();
  }

  @Test
  void parseSmartSearch_mapsBestSellerAndStripsKeywords() {
    ProductSmartSearchParser.SmartSearchIntent bestSeller =
        ProductSmartSearchParser.parseSmartSearch("điện thoại bán chạy nhất", categories);
    assertThat(bestSeller.detectedCategoryId()).isEqualTo(1L);
    assertThat(bestSeller.suggestedSort()).isEqualTo("best_seller");
    assertThat(bestSeller.coreTokens()).isEmpty();

    ProductSmartSearchParser.SmartSearchIntent hot =
        ProductSmartSearchParser.parseSmartSearch("laptop hot phổ biến", categories);
    assertThat(hot.detectedCategoryId()).isEqualTo(3L);
    assertThat(hot.suggestedSort()).isEqualTo("best_seller");
    assertThat(hot.coreTokens()).isEmpty();
  }

  @Test
  void parseSmartSearch_mapsDiscountDescAndStripsPromoAndFillerWords() {
    ProductSmartSearchParser.SmartSearchIntent discount =
        ProductSmartSearchParser.parseSmartSearch(
            "iphone 16 giảm giá sốc trả góp 0% xịn", categories);

    assertThat(discount.suggestedSort()).isEqualTo("discount_desc");
    assertThat(discount.coreTokens()).containsExactly("iphone", "16");

    ProductSmartSearchParser.SmartSearchIntent promo =
        ProductSmartSearchParser.parseSmartSearch("samsung flash sale ưu đãi", categories);
    assertThat(promo.suggestedSort()).isEqualTo("discount_desc");
    assertThat(promo.coreTokens()).containsExactly("samsung");
  }

  @Test
  void parseSmartSearch_doesNotOverrideExplicitCheapOrPremiumSort() {
    ProductSmartSearchParser.SmartSearchIntent cheapBestSeller =
        ProductSmartSearchParser.parseSmartSearch("điện thoại giá rẻ bán chạy", categories);

    assertThat(cheapBestSeller.detectedCategoryId()).isEqualTo(1L);
    assertThat(cheapBestSeller.suggestedSort()).isEqualTo("priceAsc");
    assertThat(cheapBestSeller.coreTokens()).isEmpty();
  }
}
