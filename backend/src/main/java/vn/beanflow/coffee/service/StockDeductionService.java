package vn.beanflow.coffee.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.RecipeRepository;
import vn.beanflow.coffee.repository.StockTransactionRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Trừ định lượng theo công thức món + size, CHỈ tại khu pha chế (Ingredient.barQuantity).
 * Không bao giờ trừ kho lưu trữ, không tự lấy từ kho lưu trữ, không hoàn nguyên liệu.
 * Món bán theo size bắt buộc có công thức hợp lệ của đúng size đó; không tự quy đổi theo dung tích.
 * Đơn vị trong công thức (g, ml...) được quy đổi sang đơn vị kho (kg, lít...) trước khi trừ.
 */
@Service
@RequiredArgsConstructor
public class StockDeductionService {
    private final RecipeRepository recipeRepository;
    private final IngredientRepository ingredientRepository;
    private final StockTransactionRepository transactionRepository;
    private final DatabaseSafety databaseSafety;

    /** Kiểm tra trước (không khóa) – dùng khi tạo giao dịch QR, trước khi khách trả tiền. */
    @Transactional(readOnly = true)
    public void ensureAvailable(List<OrderItem> items) { ensureAvailable(items, Map.of()); }

    /** Như trên nhưng trừ đi lượng đã giữ chỗ cho đơn đã thanh toán chưa hoàn thành. */
    @Transactional(readOnly = true)
    public void ensureAvailable(List<OrderItem> items, Map<Long, BigDecimal> reserved) {
        Map<Long, BigDecimal> required = requiredIngredients(items);
        List<Ingredient> current = new ArrayList<>();
        for (Long id : required.keySet()) current.add(ingredientRepository.findById(id).orElseThrow());
        throwIfShort(current, required, reserved);
    }

    /**
     * Lúc THANH TOÁN: không trừ nguyên liệu, chỉ khóa dòng nguyên liệu (thứ tự id) và kiểm tra
     * khu pha chế còn đủ sau khi trừ lượng đã giữ chỗ cho các đơn chờ/đang pha chế → không nhận đơn vượt tồn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveForPaidOrder(CustomerOrder order, java.util.function.Supplier<Map<Long, BigDecimal>> reservedAfterLock) {
        Map<Long, BigDecimal> required = requiredForOrder(order);
        Map<Long,String> unitsBefore=new HashMap<>();
        for(Long id:required.keySet()){Ingredient original=ingredientRepository.findById(id).orElseThrow();unitsBefore.put(id,original.getUnit()+"|"+original.getUnitsPerPackage()+"|"+original.isRecipeConfigurationRequired()+"|"+original.isMaterialConversionPending());}
        List<Ingredient> locked = new ArrayList<>();
        for (Long id : new TreeSet<>(required.keySet())) {
            Ingredient ingredient = ingredientRepository.lockById(id).orElseThrow();
            databaseSafety.refreshLockedIngredient(ingredient);
            if(!Objects.equals(unitsBefore.get(id),ingredient.getUnit()+"|"+ingredient.getUnitsPerPackage()+"|"+ingredient.isRecipeConfigurationRequired()+"|"+ingredient.isMaterialConversionPending()))
                throw new IllegalStateException("Cấu hình đơn vị nguyên liệu vừa thay đổi; kiểm tra giỏ và thanh toán lại");
            locked.add(ingredient);
        }
        // Tính lượng giữ chỗ SAU khi đã khóa: các thanh toán đồng thời được xếp hàng và thấy đơn đã commit của nhau.
        throwIfShort(locked, required, reservedAfterLock.get());
        databaseSafety.saveReservation(order.getId(), required);
        // A cake without a recipe may still be sold, but its merchandise cost is unknown.
        boolean costCoverageComplete = order.getItems().stream().noneMatch(line ->
                SupplyRules.isCake(line.getProduct()) && activeRecipe(line.getProduct(), line.getSizeLabel()) == null);
        databaseSafety.saveOrderCostSnapshot(order, required, locked, costCoverageComplete);
    }

    /** Định lượng của các đơn (bỏ qua đơn có công thức đã đổi/lỗi để không chặn đơn khác). */
    @Transactional(readOnly = true)
    public Map<Long, BigDecimal> requiredForOrders(List<CustomerOrder> orders) {
        Map<Long, BigDecimal> total = new HashMap<>();
        for (CustomerOrder o : orders) {
            try { reservedRequirements(o).forEach((k, v) -> total.merge(k, v, BigDecimal::add)); }
            catch (RuntimeException ex) {
                throw new IllegalStateException("Không xác định được nguyên liệu giữ chỗ của đơn "
                        + o.getId() + ": " + ex.getMessage(), ex);
            }
        }
        return total;
    }

    /**
     * Trừ khu pha chế khi đơn được HOÀN THÀNH (gọi trong giao dịch cập nhật trạng thái, đơn đã bị khóa dòng).
     * Khóa các dòng nguyên liệu theo thứ tự id (tránh deadlock), kiểm tra đủ rồi mới trừ.
     * Mỗi đơn chỉ trừ một lần (cờ stockDeducted + chỉ mục duy nhất order_id/ingredient_id).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deductForPaidOrder(CustomerOrder order) {
        if (order.getId() == null) throw new IllegalStateException("Đơn phải được lưu trước khi trừ nguyên liệu");
        if (Boolean.TRUE.equals(order.getStockDeducted())
                || transactionRepository.existsByTypeAndOrderId(StockTransaction.Type.SALE, order.getId())) {
            order.setStockDeducted(true);
            return;
        }
        Map<Long, BigDecimal> required = reservedRequirements(order);
        List<Ingredient> locked = new ArrayList<>();
        for (Long id : new TreeSet<>(required.keySet())) {
            Ingredient ingredient = ingredientRepository.lockById(id).orElseThrow();
            databaseSafety.refreshLockedIngredient(ingredient);
            locked.add(ingredient);
        }
        Map<Long,BigDecimal> latest=databaseSafety.reservation(order.getId());
        if(latest!=null&&!latest.isEmpty())required=latest;
        throwIfShort(locked, required);
        String note = "Hoàn thành đơn - trừ khu pha chế theo công thức - đơn " + (order.getCode() != null ? order.getCode() : "#" + order.getId());
        LocalDateTime now = LocalDateTime.now();
        for (Ingredient ingredient : locked) {
            BigDecimal quantity = required.get(ingredient.getId());
            SupplyRules.requireWhole(ingredient, quantity);
            databaseSafety.consumeBar(ingredient, quantity);
            ingredient.setBarQuantity(bar(ingredient).subtract(quantity));
            ingredientRepository.save(ingredient);
            transactionRepository.save(StockTransaction.builder()
                    .ingredient(ingredient)
                    .type(StockTransaction.Type.SALE)
                    .quantity(quantity)
                    .unitSnapshot(ingredient.getUnit())
                    .orderId(order.getId())
                    .unitCost(ingredient.getUnitCost())
                    .note(note)
                    .createdAt(now)
                    .build());
        }
        order.setStockDeducted(true);
    }

    /** Công thức của đúng món + size (món không phân size: DEFAULT). Trả về null nếu chưa thiết lập. */
    private Map<Long, BigDecimal> reservedRequirements(CustomerOrder order) {
        Map<Long, BigDecimal> snapshot = databaseSafety.reservation(order.getId());
        // Existing unpaid-stock orders predate snapshots; never rewrite their history.
        return snapshot == null || snapshot.isEmpty() ? requiredForOrder(order) : snapshot;
    }

    /** Công thức của đúng món + size (món không phân size: DEFAULT). Trả về null nếu chưa thiết lập. */
    @Transactional(readOnly = true)
    public Recipe activeRecipe(Product product, String sizeLabel) {
        String size = sizeLabel == null || sizeLabel.isBlank() ? "DEFAULT" : sizeLabel.trim().toUpperCase(Locale.ROOT);
        List<Recipe> matches = recipeRepository.findByProductIdAndSizeLabelAndActiveTrue(product.getId(), size);
        if (matches.size() > 1) throw new IllegalStateException("Món " + product.getName() + " size " + size + " có nhiều công thức đang hoạt động");
        return matches.stream().findFirst().orElse(null);
    }

    /** Định lượng cần trừ theo đơn vị kho. Chặn bán nếu món + size chưa có công thức hoặc công thức không hợp lệ. */
    private Map<Long, BigDecimal> requiredIngredients(List<OrderItem> items) {
        Map<Long, BigDecimal> required = new LinkedHashMap<>();
        for (OrderItem line : items) {
            if (line.getQuantity() <= 0) throw new IllegalArgumentException("Số lượng món phải là số nguyên dương");
            boolean cake = SupplyRules.isCake(line.getProduct());
            Recipe recipe = activeRecipe(line.getProduct(), line.getSizeLabel());
            Set<String> explicitSupplies = recipe == null ? Set.of() : recipe.getItems().stream()
                    .map(item -> item.getIngredient().getCode()).filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet());
            if (cake) { if (!explicitSupplies.contains("SUP-SPOON")) addSupply(required, "SUP-SPOON", line.getQuantity()); }
            else {
                String size = line.getSizeLabel();
                if (size == null || !Set.of("S", "M", "L").contains(size))
                    throw new IllegalStateException("Chưa xác nhận loại ly S/M/L cho món " + line.displayLabel());
                if (!explicitSupplies.contains("SUP-CUP-" + size)) addSupply(required, "SUP-CUP-" + size, line.getQuantity());
                if (!explicitSupplies.contains("SUP-STRAW")) addSupply(required, "SUP-STRAW", line.getQuantity());
                if (!explicitSupplies.contains("SUP-SPOON")) addSupply(required, "SUP-SPOON", line.getQuantity());
            }
            if (cake && recipe == null) continue;
            if (recipe == null)
                throw new IllegalStateException("Món " + line.displayLabel() + " chưa thiết lập công thức pha chế nên chưa thể bán. "
                        + "Quản lý cần thiết lập công thức cho đúng món và size trong mục Công thức pha chế.");
            List<String> problems = RecipeRules.problems(recipe);
            if (!problems.isEmpty())
                throw new IllegalStateException("Công thức " + line.displayLabel() + " chưa hợp lệ: " + String.join("; ", problems)
                        + ". Hãy sửa trong mục Công thức pha chế.");
            for (RecipeItem item : recipe.getItems()) {
                required.merge(item.getIngredient().getId(),
                        RecipeRules.perServing(item).multiply(BigDecimal.valueOf(line.getQuantity())), BigDecimal::add);
            }
        }
        return required;
    }

    public Map<Long, BigDecimal> requiredForOrder(CustomerOrder order) {
        Map<Long, BigDecimal> required = requiredIngredients(order.getItems());
        if (order.getOrderType() == CustomerOrder.OrderType.TAKEAWAY) {
            ensureSupplyAtLeast(required, "SUP-BAG", 1);
            int cakes = order.getItems().stream().filter(i -> SupplyRules.isCake(i.getProduct())).mapToInt(OrderItem::getQuantity).sum();
            if (cakes > 0) ensureSupplyAtLeast(required, "SUP-CAKE-BOX", cakes);
        }
        return required;
    }

    @Transactional(readOnly = true)
    public void ensureAvailable(CustomerOrder order, Map<Long, BigDecimal> reserved) {
        Map<Long, BigDecimal> required = requiredForOrder(order);
        List<Ingredient> current = new ArrayList<>();
        for (Long id : required.keySet()) current.add(ingredientRepository.findById(id).orElseThrow());
        throwIfShort(current, required, reserved);
    }

    private void addSupply(Map<Long, BigDecimal> required, String code, int count) {
        Ingredient supply = ingredientRepository.findByCode(code)
                .orElseThrow(() -> new IllegalStateException("Chưa cấu hình vật tư " + SupplyRules.name(code) + " (" + code + ")"));
        String expectedUnit = "SUP-CAKE-BOX".equals(code) ? "hop" : "cai";
        if (!expectedUnit.equals(UnitConverter.normalize(supply.getUnit())))
            throw new IllegalStateException(supply.getName() + ": vật tư phải có đơn vị " + (expectedUnit.equals("hop") ? "hộp" : "cái"));
        SupplyRules.requireWhole(supply, BigDecimal.valueOf(count));
        required.merge(supply.getId(), BigDecimal.valueOf(count), BigDecimal::add);
    }

    private void ensureSupplyAtLeast(Map<Long, BigDecimal> required, String code, int count) {
        Ingredient supply = ingredientRepository.findByCode(code)
                .orElseThrow(() -> new IllegalStateException("Chưa cấu hình vật tư " + SupplyRules.name(code) + " (" + code + ")"));
        BigDecimal present = required.getOrDefault(supply.getId(), BigDecimal.ZERO);
        BigDecimal missing = BigDecimal.valueOf(count).subtract(present);
        if (missing.signum() > 0) addSupply(required, code, missing.intValueExact());
    }

    private void throwIfShort(List<Ingredient> ingredients, Map<Long, BigDecimal> required) {
        throwIfShort(ingredients, required, Map.of());
    }

    private void throwIfShort(List<Ingredient> ingredients, Map<Long, BigDecimal> required, Map<Long, BigDecimal> reserved) {
        List<InsufficientIngredientException.Shortage> shortages = new ArrayList<>();
        for (Ingredient ingredient : ingredients) {
            BigDecimal needed = required.get(ingredient.getId());
            databaseSafety.requireAvailable(ingredient, needed.add(reserved.getOrDefault(ingredient.getId(), BigDecimal.ZERO)), true);
            BigDecimal available = bar(ingredient).subtract(reserved.getOrDefault(ingredient.getId(), BigDecimal.ZERO)).max(BigDecimal.ZERO);
            if (available.compareTo(needed) < 0)
                shortages.add(new InsufficientIngredientException.Shortage(ingredient.getId(), ingredient.getName(), ingredient.getUnit(),
                        plain(needed), plain(available), plain(needed.subtract(available))));
        }
        if (!shortages.isEmpty()) throw new InsufficientIngredientException(shortages);
    }

    /** Khu pha chế chưa từng nhận nguyên liệu (NULL) = chưa có gì để dùng → báo thiếu, hướng dẫn xuất kho. */
    private static BigDecimal bar(Ingredient ingredient) {
        return ingredient.getBarQuantity() == null ? BigDecimal.ZERO : ingredient.getBarQuantity();
    }

    private static String plain(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}
