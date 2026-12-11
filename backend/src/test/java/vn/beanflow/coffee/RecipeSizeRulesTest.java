package vn.beanflow.coffee;

import org.junit.jupiter.api.Test;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import vn.beanflow.coffee.service.*;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Công thức S/M/L: chưa có, không hợp lệ, hợp lệ, thiếu khu pha chế, bán từng size. */
class RecipeSizeRulesTest {
    private final IngredientRepository ingredients = mock(IngredientRepository.class);
    private final StockTransactionRepository transactions = mock(StockTransactionRepository.class);
    private final RecipeRepository recipes = mock(RecipeRepository.class);
    private final StockDeductionService service = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
    private final Ingredient coffee = Ingredient.builder().id(1L).name("Cà phê").unit("kg")
            .quantity(new BigDecimal("8")).minimumQuantity(BigDecimal.ONE).barQuantity(new BigDecimal("2")).barMinimumQuantity(BigDecimal.ZERO).build();
    private final Ingredient milk = Ingredient.builder().id(2L).name("Sữa tươi").unit("lít")
            .quantity(new BigDecimal("5")).minimumQuantity(BigDecimal.ONE).barQuantity(new BigDecimal("1")).barMinimumQuantity(BigDecimal.ZERO).build();
    private final Product latte = Product.builder().id(5L).name("Latte").category("Cà phê").price(new BigDecimal("35000"))
            .sizePrices(new LinkedHashMap<>(Map.of("S", new BigDecimal("35000"), "M", new BigDecimal("40000"), "L", new BigDecimal("45000"))))
            .sizeVolumes(new LinkedHashMap<>(Map.of("S", 350, "M", 500, "L", 700))).build();

    RecipeSizeRulesTest() {
        long supplyId = 100;
        for (String code : List.of("SUP-CUP-S", "SUP-CUP-M", "SUP-CUP-L", "SUP-STRAW", "SUP-SPOON", "SUP-BAG")) {
            Ingredient supply = Ingredient.builder().id(supplyId++).code(code).name(SupplyRules.name(code)).unit("cái")
                .quantity(BigDecimal.ZERO).minimumQuantity(BigDecimal.ZERO).barQuantity(new BigDecimal("100")).build();
            when(ingredients.findByCode(code)).thenReturn(Optional.of(supply));
            when(ingredients.findById(supply.getId())).thenReturn(Optional.of(supply));
            when(ingredients.lockById(supply.getId())).thenReturn(Optional.of(supply));
        }

        when(ingredients.lockById(1L)).thenReturn(Optional.of(coffee));
        when(ingredients.lockById(2L)).thenReturn(Optional.of(milk));
        when(ingredients.findById(1L)).thenReturn(Optional.of(coffee));
        when(ingredients.findById(2L)).thenReturn(Optional.of(milk));
        when(transactions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // Định lượng riêng do quản lý nhập cho từng size (đơn vị g/ml, kho tính kg/lít).
        stub("S", recipe("S", line(coffee, "18", "g"), line(milk, "150", "ml")));
        stub("M", recipe("M", line(coffee, "25", "g"), line(milk, "220", "ml")));
        stub("L", recipe("L", line(coffee, "32", "g"), line(milk, "300", "ml")));
    }

    private void stub(String size, Recipe r) { when(recipes.findByProductIdAndSizeLabelAndActiveTrue(5L, size)).thenReturn(r == null ? List.of() : List.of(r)); }
    private RecipeItem line(Ingredient i, String q, String unit) {
        RecipeItem item = new RecipeItem(); item.setIngredient(i); item.setQuantity(new BigDecimal(q)); item.setUnit(unit); return item;
    }
    private Recipe recipe(String size, RecipeItem... items) {
        Recipe r = new Recipe(); r.setProduct(latte); r.setSizeLabel(size); r.setActive(true);
        for (RecipeItem i : items) { i.setRecipe(r); r.getItems().add(i); }
        return r;
    }
    private CustomerOrder order(long id, String size, int qty) {
        CustomerOrder o = CustomerOrder.builder().id(id).code("BF-" + id).build();
        o.addItem(OrderItem.builder().product(latte).quantity(qty).sizeLabel(size).volumeMl(latte.getSizeVolumes().get(size)).unitPrice(BigDecimal.TEN).build());
        return o;
    }

    @Test void eachSizeDeductsItsOwnRecipeFromBarOnly() {
        service.deductForPaidOrder(order(1, "S", 1));
        service.deductForPaidOrder(order(2, "M", 2));
        service.deductForPaidOrder(order(3, "L", 1));
        // Cà phê: 0,018 + 0,05 + 0,032 = 0,1 kg; Sữa: 0,15 + 0,44 + 0,3 = 0,89 lít
        assertEquals(0, new BigDecimal("1.9").compareTo(coffee.getBarQuantity()));
        assertEquals(0, new BigDecimal("0.11").compareTo(milk.getBarQuantity()));
        assertEquals(0, new BigDecimal("8").compareTo(coffee.getQuantity()), "Kho lưu trữ không bị trừ");
        assertEquals(0, new BigDecimal("5").compareTo(milk.getQuantity()));
    }

    @Test void missingSizeRecipeBlocksSale() {
        stub("M", null);
        var ex = assertThrows(IllegalStateException.class, () -> service.ensureAvailable(order(4, "M", 1).getItems()));
        assertTrue(ex.getMessage().contains("Latte – M (500ml)") && ex.getMessage().contains("chưa thiết lập"));
    }

    @Test void invalidRecipesBlockSale() {
        stub("S", recipe("S"));                                    // không có nguyên liệu
        stub("M", recipe("M", line(coffee, "0", "g")));            // thiếu định lượng
        stub("L", recipe("L", line(coffee, "20", "hộp")));         // đơn vị không quy đổi được
        for (String size : List.of("S", "M", "L"))
            assertTrue(assertThrows(IllegalStateException.class, () -> service.ensureAvailable(order(5, size, 1).getItems()))
                    .getMessage().contains("chưa hợp lệ"), size);
        assertEquals(0, new BigDecimal("2").compareTo(coffee.getBarQuantity()));
    }

    @Test void barShortageBlocksWithoutTouchingStorage() {
        milk.setBarQuantity(new BigDecimal("0.2"));
        var ex = assertThrows(InsufficientIngredientException.class, () -> service.deductForPaidOrder(order(6, "L", 1)));
        assertEquals("Sữa tươi", ex.getShortages().get(0).name());
        assertEquals("0.1", ex.getShortages().get(0).missing());
        assertEquals(0, new BigDecimal("2").compareTo(coffee.getBarQuantity()), "Không trừ một phần");
        assertEquals(0, new BigDecimal("5").compareTo(milk.getQuantity()));
    }

    @Test void deductsOncePerOrder() {
        CustomerOrder o = order(7, "M", 1);
        service.deductForPaidOrder(o);
        service.deductForPaidOrder(o);
        assertEquals(0, new BigDecimal("1.975").compareTo(coffee.getBarQuantity()));
    }

    @Test void rulesAndUnits() {
        assertTrue(RecipeRules.problems(null).contains("Chưa thiết lập công thức"));
        assertEquals(0, new BigDecimal("0.025").compareTo(UnitConverter.convert(new BigDecimal("25"), "g", "kg")));
        assertFalse(UnitConverter.compatible("ml", "kg"));
        assertEquals(0,new BigDecimal("50").compareTo(UnitConverter.convert(new BigDecimal("0.05"),"kg","g")));
        assertEquals(0,new BigDecimal("0.05").compareTo(UnitConverter.convert(new BigDecimal("50"),"ml","lít")));
        assertEquals(0,new BigDecimal("50").compareTo(UnitConverter.convert(new BigDecimal("0.05"),"lít","ml")));
        assertThrows(IllegalArgumentException.class,()->UnitConverter.convert(new BigDecimal("1.5"),"g","kg"));
    }
}

