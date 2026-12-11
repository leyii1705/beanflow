package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

/**
 * Quy đổi đơn vị đo trong công thức sang đơn vị kho của nguyên liệu.
 * Chỉ hỗ trợ cùng nhóm: khối lượng (mg, g, kg) và thể tích (ml, l/lít). Đơn vị khác (hộp, cái, phần...) phải trùng khớp.
 * Đây là quy đổi đơn vị đo, KHÔNG phải quy đổi định lượng theo dung tích ly.
 */
public final class UnitConverter {
    private UnitConverter() {}

    private record Unit(String group, BigDecimal toBase) {}

    private static final Map<String, Unit> UNITS = Map.of(
            "mg", new Unit("mass", new BigDecimal("0.001")),
            "g", new Unit("mass", BigDecimal.ONE),
            "gam", new Unit("mass", BigDecimal.ONE),
            "kg", new Unit("mass", new BigDecimal("1000")),
            "ml", new Unit("volume", BigDecimal.ONE),
            "l", new Unit("volume", new BigDecimal("1000")),
            "lit", new Unit("volume", new BigDecimal("1000")),
            // This explicit existing unit declares its capacity; plain "hộp" has no implied volume.
            "hop (1 lit)", new Unit("volume", new BigDecimal("1000")));

    public static String normalize(String unit) {
        if (unit == null) return "";
        String s = Normalizer.normalize(unit.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace('đ', 'd');
        return s.replaceAll("\\s+", " ");
    }

    /** Có quy đổi được không (trùng tên hoặc cùng nhóm khối lượng/thể tích). */
    public static boolean compatible(String from, String to) {
        String f = normalize(from), t = normalize(to);
        if (f.isEmpty() || t.isEmpty()) return false;
        if (f.equals(t)) return true;
        Unit a = UNITS.get(f), b = UNITS.get(t);
        return a != null && b != null && a.group().equals(b.group());
    }

    /** Quy đổi chính xác sang đơn vị kho; từ chối lượng không biểu diễn được với 3 số lẻ. */
    public static BigDecimal convert(BigDecimal quantity, String from, String to) {
        String f = normalize(from), t = normalize(to);
        if (f.equals(t)) return quantity;
        if (!compatible(from, to))
            throw new IllegalArgumentException("Không quy đổi được đơn vị \"" + from + "\" sang \"" + to + "\"");
        try {
            return quantity.multiply(UNITS.get(f).toBase()).divide(UNITS.get(t).toBase(), 3, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Định lượng sau quy đổi sang " + to + " vượt độ chính xác 0,001; hãy dùng đơn vị kho nhỏ hơn", ex);
        }
    }

    public static boolean compatible(String from,String to,vn.beanflow.coffee.model.Ingredient ingredient) {
        if(compatible(from,to))return true;
        return ingredient.getUnitsPerPackage()!=null && ingredient.getUnitsPerPackage().signum()>0
            && ((normalize(from).equals(normalize(ingredient.getPackageUnit())) && normalize(to).equals(normalize(ingredient.getUnit())))
             || (normalize(to).equals(normalize(ingredient.getPackageUnit())) && normalize(from).equals(normalize(ingredient.getUnit()))));
    }

    public static BigDecimal convert(BigDecimal quantity,String from,String to,vn.beanflow.coffee.model.Ingredient ingredient) {
        if(compatible(from,to))return convert(quantity,from,to);
        if(!compatible(from,to,ingredient))throw new IllegalArgumentException("Chưa có quy cách được xác nhận để đổi "+from+" sang "+to+" của "+ingredient.getName());
        try {
            return normalize(from).equals(normalize(ingredient.getPackageUnit()))
                ? quantity.multiply(ingredient.getUnitsPerPackage()).setScale(3,RoundingMode.UNNECESSARY)
                : quantity.divide(ingredient.getUnitsPerPackage(),3,RoundingMode.UNNECESSARY);
        } catch(ArithmeticException ex){throw new IllegalArgumentException("Quy đổi đóng gói không biểu diễn chính xác ở độ chính xác kho; không làm tròn",ex);}
    }
}
