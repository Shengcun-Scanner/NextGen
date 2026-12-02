package com.wedbackendservice.nextgen.module.product.service;

import com.wedbackendservice.nextgen.core.exception.AppException;
import com.wedbackendservice.nextgen.core.exception.ErrorCode;
import com.wedbackendservice.nextgen.module.product.dto.client.response.VariantSchemaField;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import com.wedbackendservice.nextgen.module.product.entity.ProductVariant;
import java.util.*;

/** Helper xử lý schema biến thể, kiểm tra trùng tổ hợp và validate ảnh URL tách khỏi ProductsService. */
public final class ProductVariantHelper {

  private ProductVariantHelper() {}

  public static List<VariantSchemaField> resolveEffectiveVariantSchema(Category category) {
    if (category == null) return null;
    Category current = category;
    int depth = 0;
    while (current != null && depth < 10) {
      if (current.getVariantSchema() != null && !current.getVariantSchema().isEmpty()) {
        return current.getVariantSchema();
      }
      current = current.getParent();
      depth++;
    }
    return null;
  }

  public static Map<String, Object> validateAndSanitizeVariant(
      String sku,
      String color,
      Integer ramGb,
      Integer romGb,
      String connectionType,
      Map<String, Object> attributes,
      List<VariantSchemaField> schema) {
    if (schema == null || schema.isEmpty()) {
      return attributes != null ? new HashMap<>(attributes) : new HashMap<>();
    }

    Map<String, Object> sanitizedAttrs = new HashMap<>();

    for (VariantSchemaField field : schema) {
      String key = field.getKey();
      boolean isRequired = Boolean.TRUE.equals(field.getRequired());
      Object value = null;

      if ("COLUMN".equalsIgnoreCase(field.getStorage())) {
        if ("color".equalsIgnoreCase(key)) value = color;
        else if ("ramGb".equalsIgnoreCase(key)) value = ramGb;
        else if ("romGb".equalsIgnoreCase(key)) value = romGb;
        else if ("connectionType".equalsIgnoreCase(key)) value = connectionType;
      } else {
        if (attributes != null && attributes.containsKey(key)) {
          value = attributes.get(key);
          if (value != null && !value.toString().trim().isBlank()) {
            sanitizedAttrs.put(key, value);
          } else {
            value = null;
          }
        }
      }

      if (isRequired
          && (value == null || (value instanceof String && ((String) value).trim().isBlank()))) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST, "Thiếu thông tin bắt buộc: " + field.getLabel());
      }
    }

    return sanitizedAttrs;
  }

  public static void checkDuplicateVariantCombination(
      Long productId,
      String color,
      Integer ramGb,
      Integer romGb,
      String connectionType,
      Map<String, Object> attributes,
      List<ProductVariant> existingVariants) {
    if (existingVariants == null || existingVariants.isEmpty()) return;

    for (ProductVariant existing : existingVariants) {
      boolean sameColor =
          Objects.equals(
              existing.getColor() != null ? existing.getColor().trim().toLowerCase() : null,
              color != null ? color.trim().toLowerCase() : null);
      boolean sameRam = Objects.equals(existing.getRamGb(), ramGb);
      boolean sameRom = Objects.equals(existing.getRomGb(), romGb);
      boolean sameConn =
          Objects.equals(
              existing.getConnectionType() != null
                  ? existing.getConnectionType().trim().toLowerCase()
                  : null,
              connectionType != null ? connectionType.trim().toLowerCase() : null);
      boolean sameAttrs = Objects.equals(existing.getAttributes(), attributes);

      if (sameColor && sameRam && sameRom && sameConn && sameAttrs) {
        throw new AppException(
            ErrorCode.INVALID_REQUEST, "Trùng tổ hợp biến thể trong cùng sản phẩm!");
      }
    }
  }

  public static String buildVariantNameFromSchema(
      String productName, ProductVariant variant, List<VariantSchemaField> schema) {
    if (schema == null || schema.isEmpty()) {
      return buildVariantName(productName, variant.getRomGb(), variant.getColor());
    }

    List<String> parts = new ArrayList<>();
    String colorPart = null;

    for (VariantSchemaField field : schema) {
      String key = field.getKey();
      Object val = null;
      if ("COLUMN".equalsIgnoreCase(field.getStorage())) {
        if ("color".equalsIgnoreCase(key)) {
          colorPart = variant.getColor();
          continue;
        } else if ("ramGb".equalsIgnoreCase(key) && variant.getRamGb() != null) {
          val = variant.getRamGb() + (field.getUnit() != null ? field.getUnit() : "GB");
        } else if ("romGb".equalsIgnoreCase(key) && variant.getRomGb() != null) {
          val = variant.getRomGb() + (field.getUnit() != null ? field.getUnit() : "GB");
        } else if ("connectionType".equalsIgnoreCase(key) && variant.getConnectionType() != null) {
          val = variant.getConnectionType();
        }
      } else if (variant.getAttributes() != null && variant.getAttributes().containsKey(key)) {
        Object raw = variant.getAttributes().get(key);
        if (raw != null && !raw.toString().isBlank()) {
          val = raw.toString().trim() + (field.getUnit() != null ? field.getUnit() : "");
        }
      }

      if (val != null && !val.toString().isBlank()) {
        parts.add(val.toString());
      }
    }

    StringBuilder sb = new StringBuilder();
    if (!parts.isEmpty()) {
      sb.append(String.join(" / ", parts));
    }
    if (colorPart != null && !colorPart.isBlank()) {
      if (sb.length() > 0) {
        sb.append(" - ");
      }
      sb.append(colorPart.trim());
    }
    return sb.length() > 0 ? sb.toString() : (productName != null ? productName : "");
  }

  public static String buildVariantName(String productName, Integer romGb, String color) {
    StringBuilder sb = new StringBuilder(productName != null ? productName : "");
    if (romGb != null && romGb > 0) {
      sb.append(" ").append(romGb).append("GB");
    }
    if (color != null && !color.isBlank()) {
      sb.append(" - ").append(color.trim());
    }
    return sb.toString();
  }

  public static void validateImageUrlNotBase64(String imageUrl) {
    if (imageUrl != null && imageUrl.trim().toLowerCase().startsWith("data:")) {
      throw new AppException(
          ErrorCode.INVALID_REQUEST,
          "Không hỗ trợ lưu trực tiếp dữ liệu ảnh base64 (data URI). Vui lòng upload ảnh lên MinIO qua /api/v1/storage/presigned-urls hoặc dùng URL ảnh hợp lệ.");
    }
  }
}
