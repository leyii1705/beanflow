package vn.beanflow.coffee.service;

import vn.beanflow.coffee.model.*;
import java.math.BigDecimal;
import java.util.Map;

/** Stable inventory codes identify supplies; products use the existing category field. */
public final class SupplyRules {
    private SupplyRules() {}
    private static final Map<String,String> NAMES = Map.of(
        "SUP-CUP-S", "Ly size S", "SUP-CUP-M", "Ly size M", "SUP-CUP-L", "Ly size L",
        "SUP-STRAW", "Ống hút", "SUP-SPOON", "Muỗng", "SUP-BAG", "Túi mang đi", "SUP-CAKE-BOX", "Hộp đựng bánh");
    public static String name(String code) { return NAMES.getOrDefault(code, code); }
    public static boolean isSupply(Ingredient i) { return i.getCode() != null && NAMES.containsKey(i.getCode()); }
    public static boolean isCake(Product p) {
        if (p.getCategoryKind() != null) return "FOOD".equals(p.getCategoryKind());
        String category = UnitConverter.normalize(p.getCategory());
        return category.startsWith("banh") || category.equals("cake") || category.equals("cakes");
    }
    public static void requireWhole(Ingredient i, BigDecimal amount) {
        if (isSupply(i) && (amount == null || amount.signum() < 0 || amount.stripTrailingZeros().scale() > 0))
            throw new IllegalArgumentException(i.getName() + ": số lượng vật tư phải là số nguyên, đơn vị " + i.getUnit());
    }
}
