package vn.beanflow.coffee.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.model.StockTransaction;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.OrderRepository;
import vn.beanflow.coffee.repository.StockTransactionRepository;
import vn.beanflow.coffee.service.OrderService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Khu pha chế: chỉ đọc. Số liệu lấy thật từ PostgreSQL:
 * - remaining = ingredients.bar_quantity (lượng đang có tại khu pha chế)
 * - transferred = tổng phiếu OUT (xuất từ kho lưu trữ sang khu pha chế)
 * - consumed = tổng SALE (trừ khi đơn Hoàn thành)
 * - reserved = định lượng của đơn đã thanh toán đang chờ/đang pha chế (chưa trừ)
 */
@RestController
@RequestMapping("/api/bar-area")
@RequiredArgsConstructor
public class BarAreaController {
    private final IngredientRepository ingredients;
    private final StockTransactionRepository transactions;
    private final OrderRepository orders;
    private final OrderService orderService;

    public record BarIngredient(Long id, String code, String name, String unit, BigDecimal transferred, BigDecimal consumed,
                                BigDecimal remaining, BigDecimal reserved, BigDecimal available, BigDecimal minimum, boolean low) {}
    public record Transfer(Long id, LocalDateTime createdAt, String ingredient, String unit, BigDecimal quantity, String note) {}
    public record Consumption(Long id, LocalDateTime createdAt, Long orderId, String orderCode, String items,
                              String ingredient, String unit, BigDecimal quantity) {}
    public record BarArea(List<BarIngredient> ingredients, List<Transfer> transfers, List<Consumption> consumption) {}

    @GetMapping
    @Transactional(readOnly = true)
    public BarArea get() {
        Map<Long, BigDecimal> out = new HashMap<>(), sale = new HashMap<>();
        Set<Long> incompatibleHistory=new HashSet<>();
        for (StockTransaction movement : transactions.findByTypeIn(List.of(StockTransaction.Type.OUT,StockTransaction.Type.SALE))) {
            Ingredient i=movement.getIngredient();String unit=movement.getUnitSnapshot()==null?i.getUnit():movement.getUnitSnapshot();
            if(!vn.beanflow.coffee.service.UnitConverter.compatible(unit,i.getUnit(),i)){incompatibleHistory.add(i.getId());continue;}
            BigDecimal qty=vn.beanflow.coffee.service.UnitConverter.convert(movement.getQuantity(),unit,i.getUnit(),i);
            (movement.getType()==StockTransaction.Type.OUT?out:sale).merge(i.getId(),qty,BigDecimal::add);
        }
        Map<Long, BigDecimal> reserved = orderService.reservedByOpenOrders();
        List<BarIngredient> list = ingredients.findAll().stream().filter(Ingredient::isActive)
                .sorted(Comparator.comparing(Ingredient::getName, String.CASE_INSENSITIVE_ORDER))
                .map(i -> {
                    BigDecimal remaining = i.getBarQuantity();
                    BigDecimal res = reserved.getOrDefault(i.getId(), BigDecimal.ZERO);
                    BigDecimal available = remaining == null ? null : remaining.subtract(res);
                    BigDecimal min = i.getBarMinimumQuantity();
                    boolean low = available != null && min != null && available.compareTo(min) <= 0;
                    return new BarIngredient(i.getId(), i.getCode(), i.getName(), i.getUnit(),
                            incompatibleHistory.contains(i.getId())?null:out.getOrDefault(i.getId(), BigDecimal.ZERO), incompatibleHistory.contains(i.getId())?null:sale.getOrDefault(i.getId(), BigDecimal.ZERO),
                            remaining, res, available, min, low);
                }).toList();

        List<StockTransaction> recent = transactions.findTop300ByTypeInOrderByCreatedAtDesc(
                List.of(StockTransaction.Type.OUT, StockTransaction.Type.SALE));
        Set<Long> orderIds = recent.stream().map(StockTransaction::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, CustomerOrder> orderMap = orderIds.isEmpty() ? Map.of()
                : orders.findByIdIn(orderIds).stream().collect(Collectors.toMap(CustomerOrder::getId, o -> o));
        List<Transfer> transfers = new ArrayList<>();
        List<Consumption> consumption = new ArrayList<>();
        for (StockTransaction t : recent) {
            Ingredient ing = t.getIngredient();
            if (t.getType() == StockTransaction.Type.OUT) {
                transfers.add(new Transfer(t.getId(), t.getCreatedAt(), ing.getName(), t.getUnitSnapshot()==null?ing.getUnit():t.getUnitSnapshot(), t.getQuantity(), t.getNote()));
            } else {
                CustomerOrder o = t.getOrderId() == null ? null : orderMap.get(t.getOrderId());
                String items = o == null ? "" : o.getItems().stream()
                        .map(it -> it.displayLabel() + " × " + it.getQuantity()).collect(Collectors.joining(", "));
                consumption.add(new Consumption(t.getId(), t.getCreatedAt(), t.getOrderId(),
                        o == null ? (t.getOrderId() == null ? null : "#" + t.getOrderId()) : o.getCode(),
                        items, ing.getName(), t.getUnitSnapshot()==null?ing.getUnit():t.getUnitSnapshot(), t.getQuantity()));
            }
        }
        return new BarArea(list, transfers, consumption);
    }
}
