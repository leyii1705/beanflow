package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_syrup_test_20261204213519",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_SYRUP_ISOLATED_TEST", matches="true")
@Transactional
class SyrupLitreIsolatedIntegrationTest {
 @Autowired JdbcTemplate jdbc; @Autowired OrderService orders; @Autowired StatsService stats; @Autowired InventoryService inventory;
 @Autowired IngredientRepository ingredients; @Autowired ProductRepository products; @Autowired RecipeRepository recipes; @Autowired EmployeeRepository employees;
 @Autowired InvoicePdfService pdf; @Autowired jakarta.persistence.EntityManager em;
 static BigDecimal n(String s){return new BigDecimal(s);}
 void safeDb(){assertEquals("beanflow_syrup_test_20261204213519",jdbc.queryForObject("select current_database()",String.class));}
 Ingredient syrup(){return ingredients.findAll().stream().filter(i->i.getCode().equals("SYRUP-DUONG")).findFirst().orElseThrow();}

 @Test void copiedPendingOrderKeepsOriginalCostAndDeductsExactlyOnce() {
  safeDb(); var i=syrup(); assertEquals("lít",i.getUnit());
  var old=jdbc.queryForMap("select quantity,unit_snapshot,unit_cost from order_cost_snapshot_items where order_id=83 and ingredient_id=?",i.getId());
  assertEquals(0,n("20").compareTo((BigDecimal)old.get("quantity"))); assertEquals("ml",old.get("unit_snapshot"));
  BigDecimal before=i.getBarQuantity(); var date=jdbc.queryForObject("select paid_at::date from customer_orders where id=83",LocalDate.class);
  var viewer=new StatsService.Viewer(Employee.Role.MANAGER); var reportBefore=stats.summary(StatsService.Period.DAY,date,viewer);
  orders.updateStatus(83L,CustomerOrder.Status.PREPARING); orders.updateStatus(83L,CustomerOrder.Status.COMPLETED); em.flush(); em.clear();
  assertEquals(0,before.subtract(n("0.020")).compareTo(syrup().getBarQuantity()));
  var movement=jdbc.queryForMap("select quantity,unit_snapshot from stock_transactions where order_id=83 and type='SALE' and ingredient_id=?",i.getId());
  assertEquals(0,n("1000").compareTo(StatsService.historicalLineCost((BigDecimal)movement.get("quantity"),(String)movement.get("unit_snapshot"),(BigDecimal)old.get("quantity"),(String)old.get("unit_snapshot"),(BigDecimal)old.get("unit_cost"))));
  assertEquals(old,jdbc.queryForMap("select quantity,unit_snapshot,unit_cost from order_cost_snapshot_items where order_id=83 and ingredient_id=?",i.getId()));
  orders.updateStatus(83L,CustomerOrder.Status.COMPLETED); em.flush();
  assertEquals(1,jdbc.queryForObject("select count(*) from stock_transactions where order_id=83 and type='SALE' and ingredient_id=?",Integer.class,i.getId()));
  var reportAfter=stats.summary(StatsService.Period.DAY,date,viewer);
  assertEquals(0,reportBefore.current().revenue().compareTo(reportAfter.current().revenue()));
  assertEquals(0,reportBefore.cost().compareTo(reportAfter.cost())); assertEquals(0,reportBefore.profit().compareTo(reportAfter.profit()));
  assertTrue(reportAfter.ingredientUsage().stream().anyMatch(u->u.name().equals("Syrup đường")&&u.unit().equals("lít")&&u.cost()!=null&&u.cost().compareTo(n("1000"))>=0));
 }

 @Test void newSizesInventoryCheckoutPdfAndReports() throws Exception {
  safeDb(); var s=syrup(); var storage=s.getQuantity(); var bar=s.getBarQuantity();
  inventory.transact(new StockRequest(s.getId(),StockTransaction.Type.IN,n("100"),null,null,"isolated", "ml"));
  inventory.transact(new StockRequest(s.getId(),StockTransaction.Type.OUT,n("100"),null,null,"isolated", "ml")); em.flush(); em.clear();
  assertEquals(0,storage.compareTo(syrup().getQuantity())); assertEquals(0,bar.add(n("0.100")).compareTo(syrup().getBarQuantity()));
  String tag="syrup"+UUID.randomUUID().toString().replace("-","").substring(0,12);
  employees.saveAndFlush(Employee.builder().username(tag).fullName(tag).password("unused").role(Employee.Role.MANAGER).active(true).build());
  Product p=products.saveAndFlush(Product.builder().name(tag).category("Cà phê").price(n("10000")).active(true).sizePrices(new LinkedHashMap<>(Map.of("S",n("10000"),"M",n("15000"),"L",n("20000")))).sizeVolumes(new LinkedHashMap<>(Map.of("S",350,"M",500,"L",700))).build());
  s=syrup(); for(String size:List.of("S","M","L")){Recipe r=new Recipe();r.setProduct(p);r.setSizeLabel(size);r.setActive(true);RecipeItem item=new RecipeItem();item.setRecipe(r);item.setIngredient(s);item.setUnit("lít");item.setQuantity(n(size.equals("S")?"0.010":size.equals("M")?"0.020":"0.030"));r.getItems().add(item);recipes.saveAndFlush(r);}
  var viewer=new StatsService.Viewer(Employee.Role.MANAGER);var before=stats.summary(StatsService.Period.DAY,StatsService.today(),viewer);BigDecimal costs=BigDecimal.ZERO;
  for(String size:List.of("S","M","L")){var req=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(p.getId(),1,null,size,null,null)),CustomerOrder.PaymentMethod.CASH,tag+size);var order=orders.checkoutCash(req,tag);assertEquals(order.id(),orders.checkoutCash(req,tag).id());
   costs=costs.add(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,order.id()));assertTrue(pdf.generate(order.id()).length>100);
   orders.updateStatus(order.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);}
  em.flush();em.clear();assertEquals(0,bar.add(n("0.040")).compareTo(syrup().getBarQuantity()));
  var after=stats.summary(StatsService.Period.DAY,StatsService.today(),viewer);assertEquals(0,n("45000").compareTo(after.current().revenue().subtract(before.current().revenue())));
  assertEquals(0,before.costCoverage().completeOrderCount());
  assertNull(before.cost()); assertNull(before.profit());
  assertEquals(0,costs.compareTo(after.cost()));assertEquals(0,n("45000").subtract(costs).compareTo(after.profit()));
 }

 @Test void rollbackUnitAfterNewReceiptPreservesMovementAndValue() {
  safeDb(); Ingredient s=syrup(); BigDecimal original=s.getQuantity();
  var movement=inventory.transact(new StockRequest(s.getId(),StockTransaction.Type.IN,n("100"),null,null,"rollback-isolated", "ml"));
  em.flush(); em.clear();
  var before=jdbc.queryForMap("select quantity,unit_snapshot,input_quantity,input_unit from stock_transactions where id=?",movement.getId());
  assertEquals("lít",before.get("unit_snapshot"));
  jdbc.update("update inventory_order_reservations r set quantity=r.quantity*1000 from customer_orders o where r.order_id=o.id and r.ingredient_id=? and o.status in ('PENDING','PREPARING') and o.stock_deducted=false",s.getId());
  jdbc.update("update recipe_items set quantity=quantity*1000,unit='ml' where ingredient_id=? and unit='lít'",s.getId());
  jdbc.update("update ingredients set quantity=quantity*1000,bar_quantity=bar_quantity*1000,minimum_quantity=minimum_quantity*1000,bar_minimum_quantity=bar_minimum_quantity*1000,unit_cost=unit_cost/1000,unit='ml' where id=?",s.getId());
  assertEquals(0,original.multiply(n("1000")).add(n("100")).compareTo(jdbc.queryForObject("select quantity from ingredients where id=?",BigDecimal.class,s.getId())));
  assertEquals(before,jdbc.queryForMap("select quantity,unit_snapshot,input_quantity,input_unit from stock_transactions where id=?",movement.getId()));
  assertEquals(0,n("50").compareTo(jdbc.queryForObject("select unit_cost from ingredients where id=?",BigDecimal.class,s.getId())));
 }

 @Test void newPaidOrderSurvivesUnitRollbackWithCompatibleBackend() {
  safeDb();var s=syrup();String tag="rollback"+UUID.randomUUID().toString().replace("-","").substring(0,12);
  employees.saveAndFlush(Employee.builder().username(tag).fullName(tag).password("unused").role(Employee.Role.MANAGER).active(true).build());
  Product p=products.saveAndFlush(Product.builder().name(tag).category("Cà phê").price(n("10000")).active(true).sizePrices(new LinkedHashMap<>(Map.of("S",n("10000"),"M",n("15000"),"L",n("20000")))).sizeVolumes(new LinkedHashMap<>(Map.of("S",350,"M",500,"L",700))).build());
  Recipe r=new Recipe();r.setProduct(p);r.setSizeLabel("S");r.setActive(true);RecipeItem item=new RecipeItem();item.setRecipe(r);item.setIngredient(s);item.setUnit("lít");item.setQuantity(n("0.020"));r.getItems().add(item);recipes.saveAndFlush(r);
  var order=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(p.getId(),1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,tag),tag);
  var snapshot=jdbc.queryForMap("select quantity,unit_snapshot,unit_cost from order_cost_snapshot_items where order_id=? and ingredient_id=?",order.id(),s.getId());assertEquals("lít",snapshot.get("unit_snapshot"));
  BigDecimal value=jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,order.id());
  jdbc.update("update inventory_order_reservations q set quantity=q.quantity*1000 from customer_orders o where q.order_id=o.id and q.ingredient_id=? and o.status in ('PENDING','PREPARING') and o.stock_deducted=false",s.getId());
  jdbc.update("update recipe_items set quantity=quantity*1000,unit='ml' where ingredient_id=? and unit='lít'",s.getId());
  jdbc.update("update ingredients set quantity=quantity*1000,bar_quantity=bar_quantity*1000,minimum_quantity=minimum_quantity*1000,bar_minimum_quantity=bar_minimum_quantity*1000,unit_cost=unit_cost/1000,unit='ml' where id=?",s.getId());em.clear();
  BigDecimal before=syrup().getBarQuantity();orders.updateStatus(order.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);em.flush();em.clear();
  assertEquals(0,before.subtract(n("20")).compareTo(syrup().getBarQuantity()));
  var move=jdbc.queryForMap("select quantity,unit_snapshot from stock_transactions where order_id=? and ingredient_id=? and type='SALE'",order.id(),s.getId());
  assertEquals(0,n("1000").compareTo(StatsService.historicalLineCost((BigDecimal)move.get("quantity"),(String)move.get("unit_snapshot"),(BigDecimal)snapshot.get("quantity"),(String)snapshot.get("unit_snapshot"),(BigDecimal)snapshot.get("unit_cost"))));
  assertEquals(snapshot,jdbc.queryForMap("select quantity,unit_snapshot,unit_cost from order_cost_snapshot_items where order_id=? and ingredient_id=?",order.id(),s.getId()));
  assertEquals(0,value.compareTo(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,order.id())));
  assertEquals(1,jdbc.queryForObject("select count(*) from stock_transactions where order_id=? and ingredient_id=? and type='SALE'",Integer.class,order.id(),s.getId()));
 }
}
