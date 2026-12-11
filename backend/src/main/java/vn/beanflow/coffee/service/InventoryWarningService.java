package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.repository.IngredientRepository;

/** Read-only warnings. nearestExpiryDate is an aggregate hint, not a lot balance. */
@Service
@RequiredArgsConstructor
public class InventoryWarningService {
    public enum StockState { EMPTY, LOW, OK, UNKNOWN_QUANTITY, UNKNOWN_THRESHOLD }
    public enum ExpiryState { EXPIRED, TODAY, SOON, OK, UNKNOWN }
    public record Warning(Long id, StockState storageStatus, StockState barStatus,
                          BigDecimal barAvailable, BigDecimal reserved,
                          ExpiryState expiryStatus, LocalDate nearestExpiryDate,
                          String expiryBasis, boolean stockBlocked, boolean materialConversionPending) {}
    private final IngredientRepository ingredients;
    private final OrderService orders;

    public static StockState stockState(BigDecimal amount, BigDecimal threshold) {
        if (amount == null) return StockState.UNKNOWN_QUANTITY;
        if (amount.signum() <= 0) return StockState.EMPTY;
        if (threshold == null) return StockState.UNKNOWN_THRESHOLD;
        return amount.compareTo(threshold) <= 0 ? StockState.LOW : StockState.OK;
    }
    public static ExpiryState expiryState(LocalDate date, LocalDate today) {
        if (date == null) return ExpiryState.UNKNOWN;
        if (date.isBefore(today)) return ExpiryState.EXPIRED;
        if (date.equals(today)) return ExpiryState.TODAY;
        return !date.isAfter(today.plusDays(7)) ? ExpiryState.SOON : ExpiryState.OK;
    }
    public static Warning classify(Ingredient item, BigDecimal reserved, LocalDate today) {
        BigDecimal held = reserved == null ? BigDecimal.ZERO : reserved;
        BigDecimal available = item.getBarQuantity() == null ? null : item.getBarQuantity().subtract(held);
        return new Warning(item.getId(), stockState(item.getQuantity(), item.getMinimumQuantity()),
                stockState(available, item.getBarMinimumQuantity()), available, held,
                expiryState(item.getNearestExpiryDate(), today), item.getNearestExpiryDate(),
                "NEAREST_AGGREGATE", item.isStockBlocked(), item.isMaterialConversionPending());
    }
    @Transactional(readOnly = true)
    public List<Warning> list() {
        Map<Long, BigDecimal> reserved = orders.reservedByOpenOrders();
        LocalDate today = StatsService.today();
        return ingredients.findByActiveTrueOrderByIdAsc().stream()
                .map(i -> classify(i, reserved.get(i.getId()), today)).toList();
    }
}
