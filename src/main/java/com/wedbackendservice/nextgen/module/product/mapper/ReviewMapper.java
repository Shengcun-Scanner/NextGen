package com.wedbackendservice.nextgen.module.product.mapper;

import com.wedbackendservice.nextgen.module.product.dto.client.response.ReviewResponse;
import com.wedbackendservice.nextgen.module.product.entity.Review;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

@Mapper(componentModel = "spring")
public interface ReviewMapper {
  @Mapping(source = "review.orderItem.orderItemId", target = "orderItemId")
  @Mapping(source = "review.orderItem.variant.product.productId", target = "productId")
  @Mapping(source = "review.orderItem.productNameSnapshot", target = "productName")
  @Mapping(source = "review.orderItem.variant.variantName", target = "variantName")
  @Mapping(source = "review.orderItem.order.user.fullName", target = "customerName")
  @Mapping(
      target = "customerPhone",
      expression = "java(maskPhone(review != null && review.getOrderItem() != null && review.getOrderItem().getOrder() != null && review.getOrderItem().getOrder().getUser() != null ? review.getOrderItem().getOrder().getUser().getPhone() : null))")
  @Mapping(source = "imageUrls", target = "imageUrls")
  ReviewResponse toResponse(Review review, List<String> imageUrls);

  @Named("maskPhone")
  default String maskPhone(String phone) {
    if (phone == null) {
      return null;
    }
    String digits = phone.replaceAll("[^0-9]", "");
    if (digits.length() < 6) {
      return null;
    }
    return digits.substring(0, 3) + "****" + digits.substring(digits.length() - 3);
  }
}
