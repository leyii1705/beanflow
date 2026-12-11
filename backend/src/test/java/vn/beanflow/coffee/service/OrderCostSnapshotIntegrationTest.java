package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;

import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_reg_cost_run_b",
        "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_COST_TESTS", matches="true")
@AutoConfigureMockMvc
@Transactional
class OrderCostSnapshotIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired IngredientRepository ingredients;
    @Autowired ProductRepository products;
    @Autowired RecipeRepository recipes;
    @Autowired EmployeeRepository employees;
    @Autowired OrderService orders;
    @Autowired StatsService stats;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void capturesSizeAndSuppliesAtPaymentWithoutRepricingOrDuplicate() {
        assertEquals("beanflow_reg_cost_run_b", jdbc.queryForObject("select current_database()", String.class));
        jdbc.update("update customer_orders set paid_at=timestamp '2001-01-01', stock_deducted=true where paid_at is not null");
        jdbc.update("update payment_refunds set refunded_at=timestamp '2001-01-01'");
        jdbc.update("update ingredients set bar_quantity=1000, unit_cost=1, stock_blocked=false, material_conversion_pending=false, nearest_expiry_date=null where code like 'SUP-%'");
        String tag="cost"+UUID.randomUUID().toString().substring(0,8);
        var employee=employees.saveAndFlush(Employee.builder().username(tag).fullName(tag).password("unused").role(Employee.Role.MANAGER).active(true).build());
        var ingredient=ingredients.saveAndFlush(Ingredient.builder().code(tag).name(tag).unit("kg").quantity(BigDecimal.TEN)
                .minimumQuantity(BigDecimal.ZERO).barQuantity(BigDecimal.TEN).barMinimumQuantity(BigDecimal.ZERO).unitCost(new BigDecimal("100")).active(true).build());
        var product=products.saveAndFlush(Product.builder().name(tag).category("Cà phê").price(new BigDecimal("10000")).active(true)
                .sizePrices(new LinkedHashMap<>(Map.of("S",new BigDecimal("10000"),"M",new BigDecimal("15000"),"L",new BigDecimal("20000"))))
                .sizeVolumes(new LinkedHashMap<>(Map.of("S",350,"M",500,"L",700))).build());
        for (var size : List.of("S","M","L")) {
            var recipe=new Recipe(); recipe.setProduct(product); recipe.setSizeLabel(size); recipe.setActive(true);
            var line=new RecipeItem(); line.setRecipe(recipe); line.setIngredient(ingredient); line.setUnit("g");
            line.setQuantity(new BigDecimal(size.equals("S")?"50":size.equals("M")?"100":"150"));
            recipe.getItems().add(line); recipes.saveAndFlush(recipe);
        }
        long[] ids=new long[3]; int index=0;
        for (var size : List.of("S","M","L")) {
            String key=tag+size;
            var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,
                    List.of(new OrderItemRequest(product.getId(),2,null,size,null,null)),CustomerOrder.PaymentMethod.CASH,key);
            var order=orders.checkoutCash(request,employee.getUsername()); ids[index++]=order.id();
            assertEquals(order.id(),orders.checkoutCash(request,employee.getUsername()).id());
            assertEquals(1, jdbc.queryForObject("select count(*) from order_cost_snapshots where order_id=?",Integer.class,order.id()));
            BigDecimal total=jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,order.id());
            assertEquals(0,new BigDecimal(size.equals("S")?"17":size.equals("M")?"27":"37").compareTo(total));
        }
        ingredient.setUnitCost(new BigDecimal("200")); ingredients.saveAndFlush(ingredient);
        assertEquals(0,new BigDecimal("17").compareTo(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,ids[0])));
        orders.updateStatus(ids[0], CustomerOrder.Status.PREPARING);
        orders.updateStatus(ids[0], CustomerOrder.Status.COMPLETED);
        assertEquals(1,jdbc.queryForObject("select count(*) from order_cost_snapshots where order_id=?",Integer.class,ids[0]));
        var summary=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));
        assertTrue(summary.costComplete());
        assertEquals(0,new BigDecimal("81").compareTo(summary.cost()));
        assertEquals(0,new BigDecimal("89919").compareTo(summary.profit()));
        try {
            mvc.perform(get("/api/dashboard").with(user(employee.getUsername()).roles("MANAGER")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.cost").value(81)).andExpect(jsonPath("$.profit").value(89919));
            mvc.perform(get("/api/reports/summary").param("period","day").with(user(employee.getUsername()).roles("MANAGER")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.cost").value(81)).andExpect(jsonPath("$.profit").value(89919));
        } catch (Exception ex) { throw new AssertionError("Dashboard and report endpoints must agree", ex); }
        ingredient.setUnitCost(null); ingredients.saveAndFlush(ingredient);
        var missing=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.DINE_IN,null,
                List.of(new OrderItemRequest(product.getId(),1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,tag+"missing"),employee.getUsername());
        assertFalse(jdbc.queryForObject("select complete from order_cost_snapshots where order_id=?",Boolean.class,missing.id()));
        assertNull(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,missing.id()));
        var incomplete=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));
        assertFalse(incomplete.costComplete()); assertTrue(incomplete.costNote().contains(tag));
        assertTrue(incomplete.costCoverage().missingOrderIds().contains(missing.id()));
        assertEquals(0, incomplete.costCoverage().completeSales().subtract(incomplete.cost()).compareTo(incomplete.profit()));
    }

    @Test void missingPriceNeverBecomesZeroAndLegacyOrdersStayUnknown() {
        assertEquals("beanflow_reg_cost_run_b", jdbc.queryForObject("select current_database()", String.class));
        var s=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));
        assertEquals(s.costCoverage().totalOrderCount(), s.costCoverage().completeOrderCount() + s.costCoverage().missingOrderCount());
        assertEquals(s.costCoverage().missingOrderCount() == 0, s.costComplete());
        if (s.costCoverage().missingOrderCount()>0) assertFalse(s.costNote().isBlank());
    }

    @Test void managerCanChangeNullableCostWithoutChangingStockAndNegativeIsRejected() throws Exception {
        assertEquals("beanflow_reg_cost_run_b", jdbc.queryForObject("select current_database()", String.class));
        String tag="cost"+UUID.randomUUID().toString().substring(0,8);
        Ingredient ingredient=ingredients.saveAndFlush(Ingredient.builder().code(tag).name(tag).unit("kg")
                .quantity(new BigDecimal("3")).minimumQuantity(BigDecimal.ZERO).barQuantity(new BigDecimal("2"))
                .barMinimumQuantity(BigDecimal.ZERO).unitCost(null).active(true).build());
        var body=json.valueToTree(ingredient); ((com.fasterxml.jackson.databind.node.ObjectNode)body).put("unitCost",new BigDecimal("123.45"));
        mvc.perform(put("/api/inventory/ingredients/"+ingredient.getId())
                .param("confirmed","true").param("expectedUnitCost","NULL").param("costNote","Chứng từ kiểm thử")
                .with(user("manager").roles("MANAGER")).contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isOk());
        ingredients.flush();
        var row=jdbc.queryForMap("select quantity,bar_quantity,unit_cost from ingredients where id=?",ingredient.getId());
        assertEquals(0,new BigDecimal("3").compareTo((BigDecimal)row.get("quantity")));
        assertEquals(0,new BigDecimal("2").compareTo((BigDecimal)row.get("bar_quantity")));
        assertEquals(0,new BigDecimal("123.45").compareTo((BigDecimal)row.get("unit_cost")));
        ((com.fasterxml.jackson.databind.node.ObjectNode)body).put("unitCost",new BigDecimal("-1"));
        mvc.perform(put("/api/inventory/ingredients/"+ingredient.getId())
                .param("confirmed","true").param("expectedUnitCost","123.45").param("costNote","Kiểm thử")
                .with(user("manager").roles("MANAGER")).contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        ((com.fasterxml.jackson.databind.node.ObjectNode)body).put("unitCost",new BigDecimal("124"));
        mvc.perform(put("/api/inventory/ingredients/"+ingredient.getId())
                .param("confirmed","true").with(user("cashier").roles("CASHIER"))
                .contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().isForbidden());
    }
}
