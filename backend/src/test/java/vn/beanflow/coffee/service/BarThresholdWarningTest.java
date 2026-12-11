package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.repository.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BarThresholdWarningTest {
    @Test void dashboardUsesAvailableQuantityAndTreatsZeroAsConfigured() {
        IngredientRepository repo = mock(IngredientRepository.class);
        OrderService orders = mock(OrderService.class);
        Ingredient reserved = Ingredient.builder().id(1L).name("Reserved").unit("cái").quantity(new BigDecimal("20")).minimumQuantity(BigDecimal.ZERO).barQuantity(new BigDecimal("12")).barMinimumQuantity(new BigDecimal("5")).build();
        Ingredient zeroThreshold = Ingredient.builder().id(2L).name("Zero").unit("cái").quantity(BigDecimal.TEN).minimumQuantity(BigDecimal.ZERO).barQuantity(BigDecimal.ZERO).barMinimumQuantity(BigDecimal.ZERO).build();
        Ingredient unknown = Ingredient.builder().id(3L).name("Unknown").unit("cái").quantity(BigDecimal.TEN).minimumQuantity(BigDecimal.ZERO).barQuantity(null).barMinimumQuantity(new BigDecimal("2")).build();
        when(repo.findAll()).thenReturn(List.of(reserved,zeroThreshold,unknown));
        when(orders.reservedByOpenOrders()).thenReturn(Map.of(1L,new BigDecimal("7")));
        StatsService service = new StatsService(mock(OrderRepository.class),mock(ProductRepository.class),repo,mock(StockTransactionRepository.class),mock(RefundService.class),mock(JdbcTemplate.class),orders);
        var rows=service.stock();
        assertTrue(rows.stream().filter(i -> i.id()==1L).findFirst().orElseThrow().barLow());
        assertTrue(rows.stream().filter(i -> i.id()==2L).findFirst().orElseThrow().barLow());
        assertFalse(rows.stream().filter(i -> i.id()==3L).findFirst().orElseThrow().barLow());
        assertEquals(new BigDecimal("12"), rows.stream().filter(i -> i.id()==1L).findFirst().orElseThrow().bar());
    }
}
