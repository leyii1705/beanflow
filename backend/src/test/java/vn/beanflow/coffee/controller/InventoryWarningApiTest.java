package vn.beanflow.coffee.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.test.web.servlet.MockMvc;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.EmployeeRepository;
import vn.beanflow.coffee.service.InventoryWarningService;
import vn.beanflow.coffee.service.OrderService;
import vn.beanflow.coffee.service.StatsService;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = InventoryWarningController.class, excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = vn.beanflow.coffee.config.ProductImageResources.class))
@AutoConfigureMockMvc(addFilters = false)
@Import(InventoryWarningService.class)
class InventoryWarningApiTest {
    @Autowired MockMvc mvc;
    @MockBean IngredientRepository ingredients;
    @MockBean EmployeeRepository employees;
    @MockBean OrderService orders;
    private Ingredient item(long id, String storage, String min, String bar, String barMin, LocalDate expiry) {
        return Ingredient.builder().id(id).code("TEST-"+id).name("Test "+id).unit("kg")
                .quantity(new BigDecimal(storage)).minimumQuantity(new BigDecimal(min))
                .barQuantity(bar == null ? null : new BigDecimal(bar))
                .barMinimumQuantity(barMin == null ? null : new BigDecimal(barMin))
                .nearestExpiryDate(expiry).build();
    }
    @Test void apiReportsStockExpiryAndReservationsWithoutAssumingLotQuantities() throws Exception {
        LocalDate today=StatsService.today();
        List<Ingredient> data = new ArrayList<>(List.of(
            item(1,"0","10","10","5",today.plusDays(8)),
            item(2,"4","10","10","5",today.plusDays(8)),
            item(3,"10","10","10","5",today.plusDays(8)),
            item(4,"11","10","10","5",today.plusDays(8)),
            item(5,"11","10","10","5",today.plusDays(8)),
            item(6,"11","10","10","5",today.plusDays(8)),
            item(7,"11","10","10","5",today.minusDays(1)),
            item(8,"11","10","10","5",today),
            item(9,"11","10","10","5",today.plusDays(7)),
            item(10,"11","10","10","5",today.plusDays(8)),
            item(11,"11","10","10","5",null),
            item(12,"4","10","0","5",today.minusDays(1)),
            item(13,"11","10",null,"5",today.plusDays(8)),
            item(14,"11","10","1","0",today.plusDays(8))));
        when(ingredients.findByActiveTrueOrderByIdAsc()).thenReturn(data);
        when(orders.reservedByOpenOrders()).thenReturn(Map.of(5L,new BigDecimal("10"),6L,new BigDecimal("5")));
        mvc.perform(get("/api/inventory/warnings"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].storageStatus").value("EMPTY"))
            .andExpect(jsonPath("$[1].storageStatus").value("LOW"))
            .andExpect(jsonPath("$[2].storageStatus").value("LOW"))
            .andExpect(jsonPath("$[3].storageStatus").value("OK"))
            .andExpect(jsonPath("$[4].barStatus").value("EMPTY"))
            .andExpect(jsonPath("$[4].reserved").value(10))
            .andExpect(jsonPath("$[5].barStatus").value("LOW"))
            .andExpect(jsonPath("$[6].expiryStatus").value("EXPIRED"))
            .andExpect(jsonPath("$[7].expiryStatus").value("TODAY"))
            .andExpect(jsonPath("$[8].expiryStatus").value("SOON"))
            .andExpect(jsonPath("$[9].expiryStatus").value("OK"))
            .andExpect(jsonPath("$[10].expiryStatus").value("UNKNOWN"))
            .andExpect(jsonPath("$[11].storageStatus").value("LOW"))
            .andExpect(jsonPath("$[11].barStatus").value("EMPTY"))
            .andExpect(jsonPath("$[11].expiryStatus").value("EXPIRED"))
            .andExpect(jsonPath("$[11].expiryBasis").value("NEAREST_AGGREGATE"))
            .andExpect(jsonPath("$[11].expiredQuantity").doesNotExist())
            .andExpect(jsonPath("$[12].barStatus").value("UNKNOWN_QUANTITY"))
            .andExpect(jsonPath("$[13].barStatus").value("OK"));
    }
}
