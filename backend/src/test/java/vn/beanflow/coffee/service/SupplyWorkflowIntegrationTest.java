package vn.beanflow.coffee.service;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

/** Runs exclusively on a verified restore. Every business fixture rolls back. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/${BEANFLOW_SUPPLY_TEST_DATABASE:beanflow_supplies_test_20261116}",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="BEANFLOW_SUPPLY_TESTS",matches="true")
class SupplyWorkflowIntegrationTest {
 @Autowired IngredientRepository ingredients; @Autowired ProductRepository products; @Autowired RecipeRepository recipes;
 @Autowired InventoryService inventory; @Autowired OrderService orders; @Autowired StockDeductionService deduction;
 @Autowired StatsService stats; @Autowired JdbcTemplate jdbc; @Autowired PlatformTransactionManager tm;
 @Autowired org.springframework.test.web.servlet.MockMvc mvc;
 static final List<String> CODES=List.of("SUP-CUP-S","SUP-CUP-M","SUP-CUP-L","SUP-STRAW","SUP-SPOON","SUP-BAG","SUP-CAKE-BOX");
 static BigDecimal n(String value){return new BigDecimal(value);}
 static void eq(String expected,BigDecimal actual){assertEquals(0,n(expected).compareTo(actual));}
 void rollback(Runnable test){new TransactionTemplate(tm).executeWithoutResult(tx->{try{
  assertEquals(System.getenv().getOrDefault("BEANFLOW_SUPPLY_TEST_DATABASE","beanflow_supplies_test_20261116"),jdbc.queryForObject("select current_database()",String.class));test.run();
 }finally{tx.setRollbackOnly();}});}
 Ingredient supply(String code){return ingredients.findByCode(code).orElseThrow();}
 void stock(){for(String code:CODES){Ingredient i=supply(code);inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("100"),null,null,"TEST ONLY"));inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("100"),null,null,"TEST ONLY"));}}
 Product product(boolean cake,String size){
  String tag="SUPTEST-"+UUID.randomUUID().toString().substring(0,8);
  Product p=Product.builder().name(tag).category(cake?"Bánh ngọt":"Trà").price(n("10000")).build();
  if(!cake)p.setSizePrices(new LinkedHashMap<>(Map.of("S",n("10000"),"M",n("12000"),"L",n("14000"))));
  products.saveAndFlush(p);
  if(!cake){
   Ingredient raw=ingredients.saveAndFlush(Ingredient.builder().code(tag).name(tag).unit("ml").quantity(n("0")).barQuantity(n("100")).minimumQuantity(n("0")).build());
   Recipe r=new Recipe();r.setProduct(p);r.setSizeLabel(size);r.setActive(true);
   RecipeItem line=new RecipeItem();line.setRecipe(r);line.setIngredient(raw);line.setUnit("ml");line.setQuantity(n("0.125"));r.getItems().add(line);recipes.saveAndFlush(r);
  }
  return p;
 }
 OrderItemRequest line(Product p,int qty,String size){return new OrderItemRequest(p.getId(),qty,null,size,null,null);}
 OrderResponse checkout(CustomerOrder.OrderType type,List<OrderItemRequest> lines,String key){return orders.checkoutCash(new CheckoutRequest(type,"TEST ONLY",lines,CustomerOrder.PaymentMethod.CASH,key),"manager");}
 void finish(OrderResponse o){orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);}
 BigDecimal revenue(){return stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue();}
 @TestFactory Stream<DynamicTest> importsExportsAndRejectsFractions(){return CODES.stream().map(code->DynamicTest.dynamicTest(code,()->rollback(()->{
  Ingredient i=supply(code);BigDecimal storage=i.getQuantity(),bar=i.getBarQuantity();
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("100"),null,null,"TEST ONLY"));
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("30"),null,null,"TEST ONLY"));
  assertEquals(0,storage.add(n("70")).compareTo(i.getQuantity()));assertEquals(0,bar.add(n("30")).compareTo(i.getBarQuantity()));
  for(StockTransaction.Type type:List.of(StockTransaction.Type.IN,StockTransaction.Type.OUT))
   assertThrows(IllegalArgumentException.class,()->inventory.transact(new StockRequest(i.getId(),type,n("0.5"),null,null,null)));
  assertEquals(2,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=?",Integer.class,i.getId()));
 })));}
 @TestFactory Stream<DynamicTest> drinkSizes(){return List.of("S","M","L").stream().map(size->DynamicTest.dynamicTest("checkout "+size,()->rollback(()->{
  stock();Product p=product(false,size);String key=UUID.randomUUID().toString();BigDecimal before=revenue();
  var request=List.of(line(p,3,size));var o=checkout(CustomerOrder.OrderType.DINE_IN,request,key);
  assertEquals(o.id(),checkout(CustomerOrder.OrderType.DINE_IN,request,key).id());
  eq("100",supply("SUP-CUP-"+size).getBarQuantity());assertEquals(0,before.add(o.total()).compareTo(revenue()));
  finish(o);eq("97",supply("SUP-CUP-"+size).getBarQuantity());eq("97",supply("SUP-STRAW").getBarQuantity());eq("100",supply("SUP-BAG").getBarQuantity());eq("97",supply("SUP-SPOON").getBarQuantity());
  Ingredient raw=recipes.findByProductIdAndSizeLabelAndActiveTrue(p.getId(),size).get(0).getItems().get(0).getIngredient();eq("99.625",raw.getBarQuantity());
  long sales=jdbc.queryForObject("select count(*) from stock_transactions where type='SALE' and order_id=?",Long.class,o.id());assertEquals(4,sales);
  assertEquals(CustomerOrder.Status.COMPLETED,orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED).status());
  assertEquals(sales,jdbc.queryForObject("select count(*) from stock_transactions where type='SALE' and order_id=?",Long.class,o.id()));assertEquals(0,before.add(o.total()).compareTo(revenue()));
  try{mvc.perform(get("/api/v1/invoices/"+o.id()+"/pdf").with(user("manager").roles("MANAGER"))).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/pdf"));}catch(Exception e){throw new RuntimeException(e);}
 })));}
 @Test void mixedTakeawayExample(){rollback(()->{
  stock();Product tea=product(false,"M"),coffee=product(false,"L"),cake=product(true,null);
  var o=checkout(CustomerOrder.OrderType.TAKEAWAY,List.of(line(tea,2,"M"),line(coffee,1,"L"),line(cake,2,null)),UUID.randomUUID().toString());
  eq("100",supply("SUP-BAG").getBarQuantity());finish(o);
  eq("98",supply("SUP-CUP-M").getBarQuantity());eq("99",supply("SUP-CUP-L").getBarQuantity());eq("97",supply("SUP-STRAW").getBarQuantity());eq("95",supply("SUP-SPOON").getBarQuantity());eq("99",supply("SUP-BAG").getBarQuantity());
  eq("98",supply("SUP-CAKE-BOX").getBarQuantity());
  System.out.println("MIXED BEFORE cups M/L=100/100 straw/spoon/bag=100/100/100; AFTER=98/99/97/95/99; raw M/L=99.750/99.875");
 });}
 @TestFactory Stream<DynamicTest> cakeOnly(){return Arrays.stream(CustomerOrder.OrderType.values()).map(type->DynamicTest.dynamicTest("cake "+type,()->rollback(()->{
  stock();Product cake=product(true,null);var o=checkout(type,List.of(line(cake,2,null)),UUID.randomUUID().toString());finish(o);
  eq("98",supply("SUP-SPOON").getBarQuantity());eq("100",supply("SUP-STRAW").getBarQuantity());for(String size:List.of("S","M","L"))eq("100",supply("SUP-CUP-"+size).getBarQuantity());eq(type==CustomerOrder.OrderType.TAKEAWAY?"99":"100",supply("SUP-BAG").getBarQuantity());
  eq(type==CustomerOrder.OrderType.TAKEAWAY?"98":"100",supply("SUP-CAKE-BOX").getBarQuantity());
 })));}
 @TestFactory Stream<DynamicTest> shortageAtCheckoutAndCompletion(){return CODES.stream().map(code->DynamicTest.dynamicTest("shortage "+code,()->rollback(()->{
  stock();String size=code.startsWith("SUP-CUP-")?code.substring(8):"M";Product p=product(code.equals("SUP-SPOON")||code.equals("SUP-CAKE-BOX"),size);
  var type=code.equals("SUP-BAG")||code.equals("SUP-CAKE-BOX")?CustomerOrder.OrderType.TAKEAWAY:CustomerOrder.OrderType.DINE_IN;
  var o=checkout(type,List.of(line(p,2,SupplyRules.isCake(p)?null:size)),UUID.randomUUID().toString());
  orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);
  Ingredient i=supply(code);i.setBarQuantity(BigDecimal.ZERO);ingredients.saveAndFlush(i);
  var ex=assertThrows(InsufficientIngredientException.class,()->orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED));
  assertTrue(ex.getShortages().stream().anyMatch(s->s.name().equals(i.getName())&&s.missing().equals(code.equals("SUP-BAG")?"1":"2")));
  eq("0",i.getBarQuantity());assertEquals(0,jdbc.queryForObject("select count(*) from stock_transactions where order_id=? and type='SALE'",Integer.class,o.id()));
  assertThrows(InsufficientIngredientException.class,()->orders.validateCart(type,null,List.of(line(p,1,SupplyRules.isCake(p)?null:size))));
 })));}
 @Test void firstTransferDoesNotNeedBarCount(){rollback(()->{
  Ingredient i=ingredients.saveAndFlush(Ingredient.builder().code("FIRST-"+UUID.randomUUID().toString().substring(0,6)).name("TEST ONLY first").unit("kg").quantity(n("10")).barQuantity(null).minimumQuantity(n("0")).build());
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("0.125"),null,null,null));eq("9.875",i.getQuantity());eq("0.125",i.getBarQuantity());
 });}
 @Test void failedPaymentAndCancellationLeaveNoStockMovement(){rollback(()->{
  stock();Product cake=product(true,null);BigDecimal before=revenue();long count=jdbc.queryForObject("select count(*) from customer_orders",Long.class);
  assertThrows(IllegalArgumentException.class,()->orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(line(cake,1,null)),CustomerOrder.PaymentMethod.QR,"failed-test"),"manager"));
  assertEquals(count,jdbc.queryForObject("select count(*) from customer_orders",Long.class));assertEquals(0,before.compareTo(revenue()));eq("100",supply("SUP-SPOON").getBarQuantity());
  var o=checkout(CustomerOrder.OrderType.DINE_IN,List.of(line(cake,1,null)),UUID.randomUUID().toString());
  assertThrows(IllegalStateException.class,()->orders.updateStatus(o.id(),CustomerOrder.Status.CANCELLED));eq("100",supply("SUP-SPOON").getBarQuantity());
 });}
 @Test void confirmedSyrupUsesExactMlOnCompletion(){rollback(()->{
  stock();Ingredient syrup=ingredients.findByCode("SYRUP-DUONG").orElseThrow();
  inventory.transact(new StockRequest(syrup.getId(),StockTransaction.Type.IN,n("100"),null,null,"TEST ONLY"));
  inventory.transact(new StockRequest(syrup.getId(),StockTransaction.Type.OUT,n("100"),null,null,"TEST ONLY"));
  Product p=product(false,"S");Recipe r=recipes.findByProductIdAndSizeLabelAndActiveTrue(p.getId(),"S").get(0);
  RecipeItem line=new RecipeItem();line.setRecipe(r);line.setIngredient(syrup);line.setQuantity(n("12.345"));line.setUnit("ml");r.getItems().add(line);recipes.saveAndFlush(r);
  var o=checkout(CustomerOrder.OrderType.DINE_IN,List.of(line(p,2,"S")),UUID.randomUUID().toString());eq("100",syrup.getBarQuantity());finish(o);eq("75.310",syrup.getBarQuantity());eq("25",ingredients.findByCode("DUONG").orElseThrow().getQuantity());
 });}
 @Test void syrupMigrationHasNoInventedDosagesOrConvertedStock(){rollback(()->{
  eq("25",ingredients.findByCode("DUONG").orElseThrow().getQuantity());assertEquals("kg",ingredients.findByCode("DUONG").orElseThrow().getUnit());
  Ingredient syrup=ingredients.findByCode("SYRUP-DUONG").orElseThrow();assertEquals("ml",syrup.getUnit());eq("0",syrup.getQuantity());eq("0",syrup.getBarQuantity());
  assertEquals(0,jdbc.queryForObject("select count(*) from recipe_items ri join recipes r on r.id=ri.recipe_id join ingredients i on i.id=ri.ingredient_id where r.active and i.code='DUONG'",Integer.class));
  assertEquals(16,jdbc.queryForObject("select count(*) from recipe_items where ingredient_id=? and quantity is null",Integer.class,syrup.getId()));
  for(Recipe r:recipes.findByActiveTrue())if(r.getItems().stream().anyMatch(l->l.getIngredient().getId().equals(syrup.getId())))assertFalse(RecipeRules.problems(r).isEmpty());
 });}
}
