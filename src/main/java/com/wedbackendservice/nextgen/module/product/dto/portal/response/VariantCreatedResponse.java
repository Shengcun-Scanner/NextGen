package com.wedbackendservice.nextgen.module.product.dto.portal.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import lombok.*;
import lombok.experimental.FieldDefaults;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class VariantCreatedResponse {
  Long variantId;
  Long productId;
  String sku;
  String color;
  Integer ramGb;
  Integer romGb;
  BigDecimal listPrice;
  BigDecimal salePrice;
  String imageUrl;
  Boolean isActive;
  CreateProductResponse.InventorySummary inventory;
  String createdAt;
}
