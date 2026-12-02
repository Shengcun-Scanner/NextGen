package com.wedbackendservice.nextgen.module.product.service;

import com.wedbackendservice.nextgen.core.util.TextUtil;
import com.wedbackendservice.nextgen.module.product.entity.Category;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/** Helper tách ý định tìm kiếm thông minh (smart search) tách khỏi ProductsService. */
@Slf4j
public final class ProductSmartSearchParser {

  private ProductSmartSearchParser() {}

  public static String stripAccents(String input) {
    return TextUtil.stripAccents(input).toLowerCase().trim();
  }

  public record SmartSearchIntent(
      Long detectedCategoryId,
      BigDecimal detectedMinPrice,
      BigDecimal detectedMaxPrice,
      Integer detectedRam,
      Integer detectedRom,
      String suggestedSort,
      List<String> requirementKeywords,
      List<String> coreTokens) {}

  public static Long resolveCategoryIdByKeyword(
      String keywordType, Long fallbackId, List<Category> allCategories) {
    try {
      List<Category> sorted = new ArrayList<>(allCategories);
      // Prefer visible categories first, then root categories before leaf categories.
      sorted.sort(
          Comparator.comparing((Category c) -> !CategoryVisibilityHelper.isCategoryTreeVisible(c))
              .thenComparing(c -> c.getParent() != null));
      for (Category c : sorted) {
        String haystack =
            stripAccents(
                (c.getCategoryName() != null ? c.getCategoryName() : "")
                    + " "
                    + (c.getSlug() != null ? c.getSlug() : ""));
        if ("phone".equals(keywordType)
            && !haystack.contains("phu kien")
            && (haystack.contains("dien thoai") || haystack.contains("phone"))) {
          return c.getCategoryId();
        }
        if ("tablet".equals(keywordType)
            && !haystack.contains("phu kien")
            && (haystack.contains("may tinh bang")
                || haystack.contains("tablet")
                || haystack.contains("ipad"))) {
          return c.getCategoryId();
        }
        if ("laptop".equals(keywordType)
            && !haystack.contains("phu kien")
            && (haystack.contains("laptop")
                || haystack.contains("may tinh xach tay")
                || haystack.contains("macbook"))) {
          return c.getCategoryId();
        }
        if ("accessory".equals(keywordType)
            && (haystack.contains("phu kien")
                || haystack.contains("am thanh")
                || haystack.contains("accessory"))) {
          return c.getCategoryId();
        }
      }
    } catch (Exception ex) {
      log.debug("Lỗi tìm kiếm category ngầm định: {}", ex.getMessage());
    }
    return fallbackId;
  }

  public static SmartSearchIntent parseSmartSearch(String rawSearch, List<Category> allCategories) {
    if (rawSearch == null || rawSearch.isBlank()) {
      return new SmartSearchIntent(null, null, null, null, null, null, List.of(), List.of());
    }
    String text = rawSearch.toLowerCase().trim();
    String ascii = stripAccents(text);

    Long catId = null;
    BigDecimal minP = null;
    BigDecimal maxP = null;
    Integer ram = null;
    Integer rom = null;
    String sort = null;
    List<String> reqKeywords = new ArrayList<>();

    // 1. Nhận diện Danh mục (tra cứu động từ DB, fallback về ID chuẩn nếu chưa seed)
    if (ascii.contains("dien thoai")
        || ascii.contains("smartphone")
        || ascii.matches(".*\\bphone\\b.*")) {
      catId = resolveCategoryIdByKeyword("phone", 1L, allCategories);
      text =
          text.replaceAll(
              "(?i)(điện thoại di động|điện thoại|dien thoai di dong|dien thoai|smartphone|\\bphone\\b)",
              " ");
    } else if (ascii.contains("may tinh bang") || ascii.contains("tablet")) {
      catId = resolveCategoryIdByKeyword("tablet", 2L, allCategories);
      text = text.replaceAll("(?i)(máy tính bảng|may tinh bang|tablet)", " ");
    } else if (ascii.contains("laptop")
        || ascii.contains("may tinh xach tay")
        || ascii.contains("macbook")) {
      catId = resolveCategoryIdByKeyword("laptop", 3L, allCategories);
      text = text.replaceAll("(?i)(máy tính xách tay|may tinh xach tay|laptop)", " ");
    } else if (ascii.contains("phu kien")
        || ascii.contains("tai nghe")
        || ascii.contains("cu sac")
        || ascii.contains("pin du phong")
        || ascii.contains("sac du phong")
        || ascii.contains("loa ")) {
      catId = resolveCategoryIdByKeyword("accessory", 4L, allCategories);
      text = text.replaceAll("(?i)(phụ kiện di động|phụ kiện|phu kien di dong|phu kien)", " ");
    }

    // 2. Nhận diện Khoảng giá cụ thể (từ X đến Y triệu, dưới X triệu, trên X triệu)
    String asciiClean = stripAccents(text);
    Matcher rangeM =
        Pattern.compile(
                "(?:tu\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(?:trieu|tr|cu)?\\s*(?:den|-|toi)\\s*(\\d+(?:[.,]\\d+)?)\\s*(trieu|tr|cu)")
            .matcher(asciiClean);
    if (rangeM.find()) {
      minP = BigDecimal.valueOf(Double.parseDouble(rangeM.group(1).replace(',', '.')) * 1_000_000);
      maxP = BigDecimal.valueOf(Double.parseDouble(rangeM.group(2).replace(',', '.')) * 1_000_000);
      text =
          text.replaceAll(
              "(?i)(từ|tu)?\\s*\\d+([.,]\\d+)?\\s*(triệu|trieu|tr|củ|cu)?\\s*(đến|den|-|tới|toi)\\s*\\d+([.,]\\d+)?\\s*(triệu|trieu|tr|củ|cu)",
              " ");
    } else {
      Matcher underM =
          Pattern.compile(
                  "(?:duoi|nho hon|<|<=)\\s*(\\d+(?:[.,]\\d+)?)\\s*(trieu|tr|cu|k|nghin|ngan)")
              .matcher(asciiClean);
      if (underM.find()) {
        double val = Double.parseDouble(underM.group(1).replace(',', '.'));
        String unit = underM.group(2);
        double mult =
            (unit.startsWith("k") || unit.startsWith("ngh") || unit.startsWith("nga"))
                ? 1_000
                : 1_000_000;
        maxP = BigDecimal.valueOf(val * mult);
        text =
            text.replaceAll(
                "(?i)(dưới|duoi|nhỏ hơn|nho hon|<=|<)\\s*\\d+([.,]\\d+)?\\s*(triệu|trieu|tr|củ|cu|k|nghìn|nghin|ngàn|ngan)",
                " ");
      }
      Matcher overM =
          Pattern.compile("(?:tren|lon hon|>|>=|tu)\\s*(\\d+(?:[.,]\\d+)?)\\s*(trieu|tr|cu)")
              .matcher(asciiClean);
      if (overM.find()) {
        double val = Double.parseDouble(overM.group(1).replace(',', '.'));
        minP = BigDecimal.valueOf(val * 1_000_000);
        text =
            text.replaceAll(
                "(?i)(trên|tren|lớn hơn|lon hon|>=|>|từ|tu)\\s*\\d+([.,]\\d+)?\\s*(triệu|trieu|tr|củ|cu)",
                " ");
      }
      if (minP == null && maxP == null) {
        Matcher aroundM =
            Pattern.compile("\\b(?:tam|khoang|quanh)\\s*(\\d+(?:[.,]\\d+)?)\\s*(trieu|tr|cu)\\b")
                .matcher(asciiClean);
        if (aroundM.find()) {
          double val = Double.parseDouble(aroundM.group(1).replace(',', '.'));
          minP = BigDecimal.valueOf(Math.max(0.0, val - 3.0) * 1_000_000);
          maxP = BigDecimal.valueOf((val + 3.0) * 1_000_000);
          text =
              text.replaceAll(
                  "(?i)\\b(tầm|tam|khoảng|khoang|quanh)\\s*\\d+([.,]\\d+)?\\s*(triệu|trieu|tr|củ|cu)",
                  " ");
        }
      }
    }

    // 3. Nhận diện Ý định Giá rẻ / Cao cấp / Bán chạy / Giảm giá
    asciiClean = stripAccents(text);
    if (asciiClean.matches(
        ".*\\b(gia re|re nhat|binh dan|tiet kiem|gia tot|gia thap|sinh vien|re)\\b.*")) {
      sort = "priceAsc";
      text =
          text.replaceAll(
              "(?i)(giá rẻ nhất|giá rẻ|rẻ nhất|bình dân|tiết kiệm|giá tốt|giá thấp|sinh viên|gia re nhat|gia re|re nhat|binh dan|tiet kiem|gia tot|gia thap|sinh vien|\\brẻ\\b|\\bre\\b)",
              " ");
    } else if (asciiClean.matches(
        ".*\\b(cao cap|flagship|dat nhat|gia cao|sang trong|hang sang)\\b.*")) {
      sort = "priceDesc";
      text =
          text.replaceAll(
              "(?i)(cao cấp|cao cap|flagship|đắt nhất|dat nhat|giá cao|gia cao|sang trọng|sang trong|hạng sang|hang sang)",
              " ");
    }

    asciiClean = stripAccents(text);
    if (asciiClean.matches(".*\\b(ban chay nhat|ban chay|hot|pho bien)\\b.*")) {
      if (sort == null) {
        sort = "best_seller";
      }
      text =
          text.replaceAll(
              "(?i)(bán chạy nhất|ban chay nhat|bán chạy|ban chay|phổ biến nhất|pho bien nhat|phổ biến|pho bien|\\bhot\\b(?:\\s*(?:nhất|nhat))?)",
              " ");
    }

    asciiClean = stripAccents(text);
    if (asciiClean.matches(".*\\b(giam gia soc|giam gia|khuyen mai|flash sale|sale|uu dai)\\b.*")) {
      if (sort == null) {
        sort = "discount_desc";
      }
      text =
          text.replaceAll(
              "(?i)(giảm giá sốc|giam gia soc|giảm giá|giam gia|khuyến mãi|khuyen mai|flash sale|\\bsale\\b|ưu đãi|uu dai)",
              " ");
    }

    // 4. Nhận diện RAM / ROM
    asciiClean = stripAccents(text);
    Matcher ramM = Pattern.compile("ram\\s*(\\d{1,2})\\s*(?:gb|g)?").matcher(asciiClean);
    if (ramM.find()) {
      ram = Integer.parseInt(ramM.group(1));
      text = text.replaceAll("(?i)ram\\s*\\d{1,2}\\s*(gb|g)?", " ");
    }
    Matcher romM =
        Pattern.compile("(?:rom|ssd|bo nho)?\\s*(64|128|256|512|1024)\\s*(?:gb|g)|\\b(1)\\s*tb\\b")
            .matcher(asciiClean);
    if (romM.find()) {
      rom = romM.group(1) != null ? Integer.parseInt(romM.group(1)) : 1024;
      text =
          text.replaceAll(
              "(?i)(rom|ssd|bộ nhớ|bo nho)?\\s*(64|128|256|512|1024)\\s*(gb|g)|\\b1\\s*tb\\b", " ");
    }

    // 5. Nhận diện Nhu cầu sử dụng
    asciiClean = stripAccents(text);
    if (asciiClean.matches(".*\\b(gaming|choi game|chien game|cau hinh manh|game)\\b.*")) {
      reqKeywords.addAll(
          List.of(
              "gaming",
              "rog",
              "tuf",
              "legion",
              "rtx",
              "120hz",
              "144hz",
              "a17 pro",
              "a18 pro",
              "snapdragon 8",
              "m3 pro",
              "m3 max"));
      text =
          text.replaceAll(
              "(?i)(chơi game|choi game|chiến game|chien game|cấu hình mạnh|cau hinh manh|gaming|\\bgame\\b)",
              " ");
    }
    if (asciiClean.matches(".*\\b(van phong|mong nhe|hoc tap)\\b.*")) {
      reqKeywords.addAll(
          List.of("văn phòng", "mỏng nhẹ", "air", "macbook", "ipad", "zenbook", "vivobook"));
      text = text.replaceAll("(?i)(văn phòng|van phong|mỏng nhẹ|mong nhe|học tập|hoc tap)", " ");
    }
    if (asciiClean.matches(".*\\b(do hoa|ky thuat|render|thiet ke)\\b.*")) {
      reqKeywords.addAll(List.of("đồ họa", "pro", "ultra", "m3", "rtx", "xdr", "amoled"));
      text = text.replaceAll("(?i)(thiết kế đồ họa|đồ họa|do hoa|kỹ thuật|ky thuat|render)", " ");
    }
    if (asciiClean.matches(".*\\b(chup anh|camera|nhiep anh|zoom|quay phim)\\b.*")) {
      reqKeywords.addAll(
          List.of("camera", "leica", "zoom", "48mp", "50mp", "200mp", "nhiếp ảnh", "ultra", "pro"));
      text =
          text.replaceAll(
              "(?i)(chụp ảnh đẹp|chụp ảnh|chup anh dep|chup anh|nhiếp ảnh|nhiep anh|camera đẹp|camera|zoom quang|zoom|quay phim)",
              " ");
    }
    if (asciiClean.matches(".*\\b(pin trau|pin khung|pin lau|sac nhanh)\\b.*")) {
      reqKeywords.addAll(List.of("5000", "6000", "30 giờ", "sạc nhanh", "gan", "ultra", "pro max"));
      text =
          text.replaceAll(
              "(?i)(pin trâu|pin trau|pin khủng|pin khung|pin lâu|pin lau|sạc nhanh|sac nhanh)",
              " ");
    }
    if (asciiClean.matches(".*\\b(man hinh gap|gap)\\b.*")) {
      reqKeywords.addAll(List.of("fold", "flip", "gập"));
      text =
          text.replaceAll(
              "(?i)(màn hình gập|man hinh gap|điện thoại gập|dien thoai gap|\\bgập\\b|\\bgap\\b)",
              " ");
    }
    if (asciiClean.matches(".*\\b(chong on|anc)\\b.*")) {
      reqKeywords.addAll(List.of("chống ồn", "anc", "xm5", "airpods pro"));
      text = text.replaceAll("(?i)(chống ồn chủ động|chống ồn|chong on|anc)", " ");
    }
    text =
        text.replaceAll(
            "(?i)(trả góp 0%|tra gop 0%|trả góp|tra gop|chính hãng|chinh hang|mới nhất|moi nhat|tốt nhất|tot nhat|đẹp|dep|\\bxịn\\b|\\bxin\\b)",
            " ");

    // 6. Tách từ khóa gốc còn lại (bỏ stop-words tiếng Việt)
    Set<String> stopWords =
        Set.of(
            "cua", "cho", "loai", "dong", "may", "can", "mua", "tim", "co", "voi", "va", "hoac",
            "nhung", "cac", "chiec", "con");
    List<String> tokens =
        Arrays.stream(text.trim().split("\\s+"))
            .map(String::trim)
            .filter(t -> t.length() >= 2 && !stopWords.contains(stripAccents(t)))
            .toList();

    return new SmartSearchIntent(catId, minP, maxP, ram, rom, sort, reqKeywords, tokens);
  }
}
