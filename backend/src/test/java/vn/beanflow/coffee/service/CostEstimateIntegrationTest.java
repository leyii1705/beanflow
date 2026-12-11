package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.dto.ApiDtos.CheckoutRequest;
import vn.beanflow.coffee.dto.ApiDtos.OrderItemRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_reg_estimate_run_b",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_ESTIMATE_TESTS",matches="true")
@AutoConfigureMockMvc @Transactional
class CostEstimateIntegrationTest {
 @Autowired JdbcTemplate jdbc; @Autowired StatsService stats; @Autowired MockMvc mvc; @Autowired OrderService orders;
 @org.junit.jupiter.api.BeforeEach void excludeFixtureQrWithoutCost() {
  jdbc.update("update customer_orders set status='CANCELLED' where paid_at is null and payment_method='QR' and not exists (select 1 from order_cost_estimates e where e.order_id=customer_orders.id)");
 }
 @Test void reportsIncludeRecordedBackfillsAndDashboardMatches() throws Exception {
  assertEquals("beanflow_reg_estimate_run_b",jdbc.queryForObject("select current_database()",String.class));
  var summary=stats.summary(StatsService.Period.DAY,LocalDate.of(2026,11,20),new StatsService.Viewer(Employee.Role.MANAGER));
  assertTrue(summary.estimatedOrderCount()>0);
  assertNotNull(summary.cost()); assertNotNull(summary.profit());
  assertFalse(summary.costNote().isBlank());
  mvc.perform(get("/api/reports/summary").param("period","day").param("date","2026-11-20").with(user("manager").roles("MANAGER")))
    .andExpect(status().isOk()).andExpect(jsonPath("$.cost").value(summary.cost().doubleValue())).andExpect(jsonPath("$.profit").value(summary.profit().doubleValue()));
  if(StatsService.today().equals(LocalDate.of(2026,11,20)))
   mvc.perform(get("/api/dashboard").with(user("manager").roles("MANAGER")))
     .andExpect(status().isOk()).andExpect(jsonPath("$.cost").value(summary.cost().doubleValue())).andExpect(jsonPath("$.profit").value(summary.profit().doubleValue()));
 }
 @Test void saleTimeSnapshotWinsAndCancelledOrderNeverAddsRevenue(){
  long id=jdbc.queryForObject("select o.id from customer_orders o join order_cost_estimates e on e.order_id=o.id where o.paid_at::date=date '2026-11-20' and o.status='COMPLETED' and e.status='BACKFILLED_ESTIMATED' and not exists(select 1 from order_cost_snapshots s where s.order_id=o.id) order by o.id limit 1",Long.class);
  var previous=stats.summary(StatsService.Period.DAY,LocalDate.of(2026,11,20),new StatsService.Viewer(Employee.Role.MANAGER));
  BigDecimal estimate=jdbc.queryForObject("select total_cost from order_cost_estimates where order_id=?",BigDecimal.class,id);
  jdbc.update("insert into order_cost_snapshots(order_id,captured_at,complete,total_cost) values (?,localtimestamp,true,1)",id);
  var snap=stats.summary(StatsService.Period.DAY,LocalDate.of(2026,11,20),new StatsService.Viewer(Employee.Role.MANAGER));
  assertEquals(0,previous.cost().subtract(estimate).add(BigDecimal.ONE).compareTo(snap.cost()));
  assertEquals(previous.estimatedOrderCount()-1,snap.estimatedOrderCount());
  jdbc.update("update customer_orders set status='CANCELLED' where id=?",id);
  var cancelled=stats.summary(StatsService.Period.DAY,LocalDate.of(2026,11,20),new StatsService.Viewer(Employee.Role.MANAGER));
  assertEquals(previous.current().orderCount()-1,cancelled.current().orderCount());
 }
 @Test void cakeCostIncludesMerchandiseAndMissingRecipeIsNotZero(){
  jdbc.update("update ingredients set bar_quantity=1000,unit_cost=2,stock_blocked=false,material_conversion_pending=false,nearest_expiry_date=null");
  var request=new CheckoutRequest(CustomerOrder.OrderType.DINE_IN,null,List.of(new OrderItemRequest(8L,1,null,null,null,null)),
        CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString());
  var order=orders.checkoutCash(request,"manager");
  assertTrue(jdbc.queryForObject("select complete from order_cost_snapshots where order_id=?",Boolean.class,order.id()));
  assertEquals(1,jdbc.queryForObject("select count(*) from order_cost_snapshot_items s join ingredients i on i.id=s.ingredient_id where s.order_id=? and i.code='CROISSANT'",Integer.class,order.id()));
  assertEquals(0,new BigDecimal("4").compareTo(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,order.id())));
  jdbc.update("update recipes set active=false where product_id=8 and size_label='DEFAULT'");
  var noRecipe=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.DINE_IN,null,List.of(new OrderItemRequest(8L,1,null,null,null,null)),
        CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString()),"manager");
  assertFalse(jdbc.queryForObject("select complete from order_cost_snapshots where order_id=?",Boolean.class,noRecipe.id()));
  assertNull(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,noRecipe.id()));
 }
}
