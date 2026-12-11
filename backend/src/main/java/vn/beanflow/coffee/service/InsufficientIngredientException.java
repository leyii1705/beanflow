package vn.beanflow.coffee.service;

import java.util.List;

/** Khu pha chế không đủ nguyên liệu: chặn thanh toán, liệt kê nguyên liệu và lượng thiếu. */
public class InsufficientIngredientException extends IllegalStateException {
    public record Shortage(Long ingredientId, String name, String unit, String required, String available, String missing) {}

    private final List<Shortage> shortages;

    public InsufficientIngredientException(List<Shortage> shortages) {
        super("Khu pha chế không đủ nguyên liệu: " + String.join("; ", shortages.stream()
                .map(s -> s.name() + " thiếu " + s.missing() + " " + s.unit() + " (cần " + s.required() + ", còn " + s.available() + ")")
                .toList()) + ". Hãy xuất kho sang khu pha chế trước khi thanh toán.");
        this.shortages = List.copyOf(shortages);
    }

    public List<Shortage> getShortages() { return shortages; }
}
