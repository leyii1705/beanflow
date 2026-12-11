package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Quy tắc size cho món: mọi món nước (không thuộc nhóm bánh/đồ ăn) bán theo size S/M/L.
 * Giá mặc định khi món nước chưa khai báo giá size: S = giá gốc, M = +5.000, L = +10.000.
 * Quản lý có thể sửa lại giá từng size tại Thực đơn > Sửa món.
 */
public final class ProductSizeRules {
    public static final List<String> SIZES = List.of("S", "M", "L");
    private static final List<String> FOOD_CATEGORIES = List.of("bánh ngọt", "bánh", "đồ ăn", "đồ ăn vặt");
    private static final BigDecimal STEP = new BigDecimal("5000");

    private ProductSizeRules() {}

    public static boolean isDrink(String category) {
        if (category == null || category.isBlank()) return false;
        return !FOOD_CATEGORIES.contains(category.trim().toLowerCase(Locale.ROOT));
    }

    /** Dung tích mặc định (ml): S=350, M=500, L=700. */
    public static Map<String, Integer> defaultSizeVolumes() {
        Map<String, Integer> volumes = new LinkedHashMap<>();
        volumes.put("S", 350);
        volumes.put("M", 500);
        volumes.put("L", 700);
        return volumes;
    }

    public static Map<String, BigDecimal> defaultSizePrices(BigDecimal basePrice) {
        BigDecimal base = basePrice == null ? BigDecimal.ZERO : basePrice;
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        prices.put("S", base);
        prices.put("M", base.add(STEP));
        prices.put("L", base.add(STEP).add(STEP));
        return prices;
    }
}
