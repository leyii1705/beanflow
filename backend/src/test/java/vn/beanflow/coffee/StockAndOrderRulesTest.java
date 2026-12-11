package vn.beanflow.coffee;

import org.junit.jupiter.api.Test;
import vn.beanflow.coffee.dto.ApiDtos.StockRequest;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import vn.beanflow.coffee.service.*;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Ví dụ đề bài: kho 10kg → xuất 2kg → kho 8kg, pha chế 2kg → bán 0,1kg → kho 8kg, pha chế 1,9kg. */
class StockAndOrderRulesTest {
    private final IngredientRepository ingredients = mock(IngredientRepository.class);
    private final StockTransactionRepository transactions = mock(StockTransactionRepository.class);
    private final RecipeRepository recipes = mock(RecipeRepository.class);
    private final Ingredient coffee = Ingredient.builder().id(1L).code("CF").name("Cà phê").unit("kg")
            .quantity(new BigDecimal("10")).minimumQuantity(BigDecimal.ONE).barQuantity(BigDecimal.ZERO).barMinimumQuantity(BigDecimal.ZERO).build();
    private final Product product = Product.builder().id(5L).name("Cà phê sữa").category("Cà phê").price(new BigDecimal("30000")).build();

    StockAndOrderRulesTest() {
        long supplyId = 100;
        for (String code : List.of("SUP-CUP-S", "SUP-CUP-M", "SUP-CUP-L", "SUP-STRAW", "SUP-SPOON", "SUP-BAG")) {
            Ingredient supply = Ingredient.builder().id(supplyId++).code(code).name(SupplyRules.name(code)).unit("cái")
                .quantity(BigDecimal.ZERO).minimumQuantity(BigDecimal.ZERO).barQuantity(new BigDecimal("100")).build();
            when(ingredients.findByCode(code)).thenReturn(Optional.of(supply));
            when(ingredients.findById(supply.getId())).thenReturn(Optional.of(supply));
            when(ingredients.lockById(supply.getId())).thenReturn(Optional.of(supply));
        }
        Ingredient boxes = Ingredient.builder().id(106L).code("SUP-CAKE-BOX").name("Hộp đựng bánh").unit("hộp")
            .quantity(BigDecimal.ZERO).minimumQuantity(BigDecimal.ZERO).barQuantity(new BigDecimal("100")).build();
        when(ingredients.findByCode("SUP-CAKE-BOX")).thenReturn(Optional.of(boxes));
        when(ingredients.findById(106L)).thenReturn(Optional.of(boxes));
        when(ingredients.lockById(106L)).thenReturn(Optional.of(boxes));
        when(ingredients.lockById(1L)).thenReturn(Optional.of(coffee));
        when(ingredients.findById(1L)).thenReturn(Optional.of(coffee));
        when(transactions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        Recipe recipe = new Recipe();
        recipe.setProduct(product);
        recipe.setSizeLabel("M");
        RecipeItem item = new RecipeItem();
        item.setIngredient(coffee);
        item.setUnit("kg");
        item.setQuantity(new BigDecimal("0.05"));
        recipe.getItems().add(item);
        when(recipes.findByProductIdAndSizeLabelAndActiveTrue(5L, "M")).thenReturn(List.of(recipe));
    }

    private CustomerOrder order(int qty) {
        CustomerOrder o = CustomerOrder.builder().id(99L).code("BF-99").build();
        o.addItem(OrderItem.builder().product(product).quantity(qty).sizeLabel("M").volumeMl(500).unitPrice(new BigDecimal("35000")).build());
        return o;
    }

    @Test void cakeBoxesFollowCakeQuantityAndTakeawayOnly() {
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        Product cake = Product.builder().id(7L).name("Bánh").category("Bánh ngọt").price(BigDecimal.ONE).build();
        for (int quantity : List.of(1, 3)) {
            CustomerOrder takeaway = CustomerOrder.builder().orderType(CustomerOrder.OrderType.TAKEAWAY).build();
            takeaway.addItem(OrderItem.builder().product(cake).quantity(quantity).unitPrice(BigDecimal.ONE).build());
            assertEquals(0, BigDecimal.valueOf(quantity).compareTo(deduction.requiredForOrder(takeaway).get(106L)));
            takeaway.setOrderType(CustomerOrder.OrderType.DINE_IN);
            assertFalse(deduction.requiredForOrder(takeaway).containsKey(106L));
        }
        CustomerOrder mixed = order(2); mixed.setOrderType(CustomerOrder.OrderType.TAKEAWAY);
        mixed.addItem(OrderItem.builder().product(cake).quantity(2).unitPrice(BigDecimal.ONE).build());
        var required = deduction.requiredForOrder(mixed);
        assertEquals(0, new BigDecimal("2").compareTo(required.get(106L)));
        assertEquals(0, new BigDecimal("4").compareTo(required.get(104L)));
        assertEquals(0, BigDecimal.ONE.compareTo(required.get(105L)));
        CustomerOrder drinks = order(1); drinks.setOrderType(CustomerOrder.OrderType.TAKEAWAY);
        assertFalse(deduction.requiredForOrder(drinks).containsKey(106L));
    }

    @Test void suppliesExplicitlyInRecipeAreNotCountedTwice() {
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        Recipe recipe=recipes.findByProductIdAndSizeLabelAndActiveTrue(5L, "M").get(0);
        Ingredient cup=ingredients.findByCode("SUP-CUP-M").orElseThrow();
        RecipeItem item=new RecipeItem(); item.setIngredient(cup); item.setQuantity(BigDecimal.ONE); item.setUnit("cái");
        recipe.getItems().add(item);
        CustomerOrder o=order(2); o.setOrderType(CustomerOrder.OrderType.TAKEAWAY);
        assertEquals(0,new BigDecimal("2").compareTo(deduction.requiredForOrder(o).get(cup.getId())));
    }

    @Test void missingCakeBoxesRejectsWithoutAnySale() {
        Ingredient box = ingredients.findByCode("SUP-CAKE-BOX").orElseThrow();
        box.setBarQuantity(BigDecimal.ZERO);
        Product cake = Product.builder().id(7L).name("Bánh").category("Bánh ngọt").price(BigDecimal.ONE).build();
        CustomerOrder order = CustomerOrder.builder().id(99L).orderType(CustomerOrder.OrderType.TAKEAWAY).build();
        order.addItem(OrderItem.builder().product(cake).quantity(3).unitPrice(BigDecimal.ONE).build());
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        var shortage = assertThrows(InsufficientIngredientException.class, () -> deduction.deductForPaidOrder(order));
        assertTrue(shortage.getShortages().stream().anyMatch(s -> s.name().equals("Hộp đựng bánh") && s.missing().equals("3")));
        verify(transactions, never()).save(any());
    }

    @Test void importExportSaleOnlyTouchesBarArea() {
        InventoryService inventory = new InventoryService(ingredients, transactions, mock(DatabaseSafety.class));
        inventory.transact(new StockRequest(1L, StockTransaction.Type.OUT, new BigDecimal("2"), null, null, null));
        assertEquals(0, new BigDecimal("8").compareTo(coffee.getQuantity()));
        assertEquals(0, new BigDecimal("2").compareTo(coffee.getBarQuantity()));
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        CustomerOrder o = order(2);
        deduction.deductForPaidOrder(o);
        assertEquals(0, new BigDecimal("8").compareTo(coffee.getQuantity()), "Không trừ kho lưu trữ lần hai");
        assertEquals(0, new BigDecimal("1.9").compareTo(coffee.getBarQuantity()));
        deduction.deductForPaidOrder(o); // lặp lại: không trừ lần hai
        assertEquals(0, new BigDecimal("1.9").compareTo(coffee.getBarQuantity()));
    }

    @Test void shortageAtBarBlocksAndNeverUsesStorage() {
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        var ex = assertThrows(InsufficientIngredientException.class, () -> deduction.deductForPaidOrder(order(1)));
        assertEquals("0.05", ex.getShortages().get(0).missing());
        assertEquals(0, new BigDecimal("10").compareTo(coffee.getQuantity()));
        verify(transactions, never()).save(any());
    }

    @Test void paymentDoesNotDeductCompletionDeductsExactlyOnce() {
        OrderRepository orders = mock(OrderRepository.class);
        coffee.setBarQuantity(new BigDecimal("2"));
        CustomerOrder o = order(1);
        o.setStatus(CustomerOrder.Status.PREPARING);
        o.setPaidAt(java.time.LocalDateTime.now());
        o.setTotal(BigDecimal.ONE);
        o.setStockDeducted(false);
        when(orders.lockById(99L)).thenReturn(Optional.of(o));
        when(orders.save(any())).thenAnswer(inv -> inv.getArgument(0));
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        OrderService service = new OrderService(orders, mock(ProductRepository.class), mock(EmployeeRepository.class), deduction, mock(DatabaseSafety.class));
        service.updateStatus(99L, CustomerOrder.Status.COMPLETED);
        assertEquals(0, new BigDecimal("1.95").compareTo(coffee.getBarQuantity()));
        assertEquals(0, new BigDecimal("99").compareTo(ingredients.findByCode("SUP-CUP-M").orElseThrow().getBarQuantity()));
        assertEquals(0, new BigDecimal("99").compareTo(ingredients.findByCode("SUP-STRAW").orElseThrow().getBarQuantity()));
        assertEquals(0, new BigDecimal("99").compareTo(ingredients.findByCode("SUP-SPOON").orElseThrow().getBarQuantity()));
        assertEquals(0, new BigDecimal("100").compareTo(ingredients.findByCode("SUP-BAG").orElseThrow().getBarQuantity()));
        assertEquals(Boolean.TRUE, o.getStockDeducted());
        assertEquals(CustomerOrder.Status.COMPLETED, service.updateStatus(99L, CustomerOrder.Status.COMPLETED).status());
        assertEquals(0, new BigDecimal("1.95").compareTo(coffee.getBarQuantity()), "Không trừ lần hai");
        assertEquals(0, new BigDecimal("99").compareTo(ingredients.findByCode("SUP-SPOON").orElseThrow().getBarQuantity()));
    }

    @Test void legacyOrdersAreNotDeductedAgainOnCompletion() {
        OrderRepository orders = mock(OrderRepository.class);
        coffee.setBarQuantity(new BigDecimal("2"));
        CustomerOrder o = order(1);
        o.setStatus(CustomerOrder.Status.PREPARING);
        o.setPaidAt(java.time.LocalDateTime.now());
        o.setTotal(BigDecimal.ONE);
        o.setStockDeducted(true); // đã trừ lúc thanh toán theo quy trình cũ
        when(orders.lockById(99L)).thenReturn(Optional.of(o));
        when(orders.save(any())).thenAnswer(inv -> inv.getArgument(0));
        StockDeductionService deduction = new StockDeductionService(recipes, ingredients, transactions, mock(DatabaseSafety.class));
        new OrderService(orders, mock(ProductRepository.class), mock(EmployeeRepository.class), deduction, mock(DatabaseSafety.class))
                .updateStatus(99L, CustomerOrder.Status.COMPLETED);
        assertEquals(0, new BigDecimal("2").compareTo(coffee.getBarQuantity()));
    }

    @Test void statusOnlyMovesForwardAndCannotCancel() {
        OrderRepository orders = mock(OrderRepository.class);
        CustomerOrder o = CustomerOrder.builder().id(3L).status(CustomerOrder.Status.PENDING)
                .paidAt(java.time.LocalDateTime.now()).stockDeducted(true).total(BigDecimal.ONE).build();
        when(orders.lockById(3L)).thenReturn(Optional.of(o));
        when(orders.save(any())).thenAnswer(inv -> inv.getArgument(0));
        OrderService service = new OrderService(orders, mock(ProductRepository.class), mock(EmployeeRepository.class), mock(StockDeductionService.class), mock(DatabaseSafety.class));
        assertThrows(IllegalStateException.class, () -> service.updateStatus(3L, CustomerOrder.Status.CANCELLED));
        assertThrows(IllegalStateException.class, () -> service.updateStatus(3L, CustomerOrder.Status.COMPLETED));
        assertEquals(CustomerOrder.Status.PREPARING, service.updateStatus(3L, CustomerOrder.Status.PREPARING).status());
        assertEquals(CustomerOrder.Status.COMPLETED, service.updateStatus(3L, CustomerOrder.Status.COMPLETED).status());
        assertEquals(CustomerOrder.Status.COMPLETED, service.updateStatus(3L, CustomerOrder.Status.COMPLETED).status());
    }
}

