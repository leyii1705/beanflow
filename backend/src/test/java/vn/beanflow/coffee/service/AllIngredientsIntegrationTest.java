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
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

/** Every source ingredient is tested as-is; hypothetical fixtures are explicitly test-only. All cases roll back. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_all_inventory_test_20261116",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_ALL_INGREDIENT_TESTS",matches="true")
@AutoConfigureMockMvc
class AllIngredientsIntegrationTest {
 @Autowired JdbcTemplate jdbc;
 @Autowired IngredientRepository ingredients;
 @Autowired RecipeRepository recipes;
 @Autowired ProductRepository products;
 @Autowired InventoryService inventory;
 @Autowired OrderService orders;
 @Autowired StockDeductionService deduction;
 @Autowired DatabaseSafety safety;
 @Autowired StatsService stats;
 @Autowired PlatformTransactionManager tm;
 @Autowired jakarta.validation.Validator validator;
 @Autowired org.springframework.test.web.servlet.MockMvc mvc;
 @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
 @Autowired RecipeCoverageService coverage;
 static BigDecimal n(String s){return new BigDecimal(s);}
 void eq(BigDecimal expected,BigDecimal actual){assertEquals(0,expected.compareTo(actual));}
 void rollback(Runnable run){new TransactionTemplate(tm).executeWithoutResult(status->{try{assertEquals("beanflow_all_inventory_test_20261116",jdbc.queryForObject("select current_database()",String.class));run.run();}finally{status.setRollbackOnly();}});}
 @TestFactory Stream<DynamicTest> allSourceIngredientsAsIs(){
  return ingredients.findAll().stream().map(source->DynamicTest.dynamicTest("SOURCE "+source.getId()+" "+source.getCode(),()->rollback(()->{
   Ingredient i=ingredients.findById(source.getId()).orElseThrow();
   BigDecimal storage=i.getQuantity(),bar=i.getBarQuantity();
   long history=jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=?",Long.class,i.getId());
   boolean known=bar!=null && Boolean.TRUE.equals(jdbc.queryForObject("select bool_and(bar_remaining_quantity is not null) from inventory_batches where ingredient_id=?",Boolean.class,i.getId()));
   boolean usable=known && Boolean.TRUE.equals(jdbc.queryForObject("select coalesce(sum(remaining_quantity-bar_remaining_quantity) filter(where status='AVAILABLE' and expires_at>=?),0)>=0.001 from inventory_batches where ingredient_id=?",Boolean.class,StatsService.today(),i.getId()));
   if(usable){
    inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("0.001"),StatsService.today().plusDays(365),null,"test-only as-is import"));
    inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("0.001"),null,null,"test-only as-is export"));
    eq(storage,i.getQuantity());eq(bar.add(n("0.001")),i.getBarQuantity());
    assertEquals(history+2,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=?",Long.class,i.getId()));
   }else{
    assertThrows(IllegalStateException.class,()->safety.requireAvailable(i,n("0.001"),false));
    eq(storage,i.getQuantity());assertEquals(bar,i.getBarQuantity());
    assertEquals(history,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=?",Long.class,i.getId()));
   }
  })));
 }
 @TestFactory Stream<DynamicTest> mechanismForEverySourceUnitWithExplicitTestFixtures(){
  return ingredients.findAll().stream().map(source->DynamicTest.dynamicTest("FIXTURE "+source.getCode()+" ["+source.getUnit()+"]",()->rollback(()->{
   String tag="all"+UUID.randomUUID().toString().replace("-","").substring(0,12);
   Ingredient i=ingredients.saveAndFlush(Ingredient.builder().code(tag).name("TEST ONLY "+source.getName()).unit(source.getUnit()).quantity(n("0")).minimumQuantity(n("0")).barQuantity(n("0")).barMinimumQuantity(n("0")).build());
   inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("1"),StatsService.today().plusDays(20),null,tag));
   inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("9"),StatsService.today().plusDays(10),null,tag));
   inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("2"),null,null,tag));
   eq(n("8"),i.getQuantity());eq(n("2"),i.getBarQuantity());
   eq(n("2"),jdbc.queryForObject("select bar_remaining_quantity from inventory_batches where ingredient_id=? and expires_at=?",BigDecimal.class,i.getId(),StatsService.today().plusDays(10)));
   eq(n("0"),jdbc.queryForObject("select bar_remaining_quantity from inventory_batches where ingredient_id=? and expires_at=?",BigDecimal.class,i.getId(),StatsService.today().plusDays(20)));
   Product p=products.saveAndFlush(Product.builder().name(tag).category("Bánh ngọt").price(n("10000")).active(true).build());
   Recipe r=new Recipe();r.setProduct(p);r.setSizeLabel("DEFAULT");r.setActive(true);
   RecipeItem line=new RecipeItem();line.setRecipe(r);line.setIngredient(i);
   boolean mass=UnitConverter.normalize(i.getUnit()).equals("kg"),volume=UnitConverter.normalize(i.getUnit()).equals("lit");
   line.setUnit(mass?"g":volume?"ml":i.getUnit());line.setQuantity(mass||volume?n("50"):n("0.05"));r.getItems().add(line);recipes.saveAndFlush(r);
   BigDecimal revenue=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue();
   var order=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,tag,List.of(new OrderItemRequest(p.getId(),2,null,null,null,null)),CustomerOrder.PaymentMethod.CASH,tag),"manager");
   eq(n("2"),i.getBarQuantity());eq(n("0.1"),orders.reservedByOpenOrders().get(i.getId()));
   eq(revenue.add(n("20000")),stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue());
   orders.updateStatus(order.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);
   eq(n("8"),i.getQuantity());eq(n("1.9"),i.getBarQuantity());
   assertThrows(IllegalStateException.class,()->orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED));
   assertEquals(1,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=? and type='SALE'",Integer.class,i.getId()));
  })));
 }
 @TestFactory Stream<DynamicTest> everyActualRecipeAndSize(){
  return recipes.findByActiveTrue().stream().map(recipe->DynamicTest.dynamicTest("RECIPE "+recipe.getId()+" "+recipe.getProduct().getName()+" "+recipe.getSizeLabel(),()->rollback(()->{
   Recipe r=recipes.findById(recipe.getId()).orElseThrow();assertTrue(RecipeRules.problems(r).isEmpty(),()->RecipeRules.problems(r).toString());
   for(RecipeItem line:r.getItems()){
    BigDecimal amount=RecipeRules.perServing(line);assertTrue(amount.signum()>0);assertTrue(amount.stripTrailingZeros().scale()<=3);
   }
  })));
 }
 @Test void ingredientPrecisionMustNotSilentlyRound(){
  Ingredient i=Ingredient.builder().code("precision").name("precision").unit("kg").quantity(n("0.0004")).minimumQuantity(n("0")).barQuantity(n("0")).build();
  assertFalse(validator.validate(i).isEmpty(),"0.0004 must be rejected, not rounded to zero");
 }
 @Test void depletedLotMustRefreshNearestExpiry(){rollback(()->{
  String tag="expiry"+UUID.randomUUID().toString().substring(0,8);
  Ingredient i=ingredients.saveAndFlush(Ingredient.builder().code(tag).name(tag).unit("kg").quantity(n("8")).minimumQuantity(n("0")).barQuantity(n("2")).nearestExpiryDate(StatsService.today().plusDays(1)).build());
  for(int days:List.of(1,30)){BigDecimal q=days==1?n("2"):n("8");jdbc.update("insert into inventory_batches(code,ingredient_id,unit,initial_quantity,remaining_quantity,bar_remaining_quantity,received_at,expires_at,status) values (?,?,'kg',?,?,?,current_date,?,'AVAILABLE')",tag+days,i.getId(),q,q,days==1?n("2"):n("0"),StatsService.today().plusDays(days));}
  safety.consumeBar(i,n("2"));assertEquals(StatsService.today().plusDays(30),i.getNearestExpiryDate());
 });}
 @Test void overflowingBalanceIsRejectedBeforeWriting(){rollback(()->{
  Ingredient i=ingredients.findById(1L).orElseThrow();BigDecimal before=i.getQuantity();
  assertThrows(IllegalArgumentException.class,()->inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("999999999.999"),StatsService.today().plusDays(365),null,null)));
  eq(before,i.getQuantity());
 });}
 @Test void batchApiMapsEveryIngredientAndShowsEffectiveExpiryWithoutEditingStatus() throws Exception {
  var rows=json.readTree(mvc.perform(get("/api/inventory/reconciliation/batches").with(user("manager").roles("MANAGER"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  assertEquals(jdbc.queryForObject("select count(*) from inventory_batches",Integer.class),rows.size());
  for(var row:rows){
   var original=jdbc.queryForMap("select ingredient_id,status,expires_at,bar_remaining_quantity from inventory_batches where id=?",row.get("id").asLong());
   assertEquals(((Number)original.get("ingredient_id")).longValue(),row.get("ingredient_id").asLong());
   LocalDate expiry=((java.sql.Date)original.get("expires_at")).toLocalDate();
   String expected=expiry.isBefore(StatsService.today())?"EXPIRED":!"AVAILABLE".equals(original.get("status"))?String.valueOf(original.get("status")):original.get("bar_remaining_quantity")==null?"UNRECONCILED":"AVAILABLE";
   assertEquals(expected,row.get("effective_status").asText());assertEquals(original.get("status"),row.get("status").asText());
  }
 }
 @Test void ingredientApiRejectsPrecisionBeyondSchema() throws Exception {
  mvc.perform(post("/api/inventory/ingredients").with(user("manager").roles("MANAGER")).contentType("application/json")
   .content("{\"code\":\"bad-precision\",\"name\":\"test\",\"unit\":\"kg\",\"quantity\":0.0004,\"minimumQuantity\":0}"))
   .andExpect(status().isBadRequest());
 }
 @Test void inventoryTextLengthsAreValidatedBeforeDatabaseWrite() throws Exception {
  long before=jdbc.queryForObject("select count(*) from stock_transactions",Long.class);
  for(String field:List.of("supplier","note")){
   Map<String,Object> body=new LinkedHashMap<>();body.put("ingredientId",1);body.put("type","IN");body.put("quantity",n("0.001"));body.put("expiryDate",StatsService.today().plusDays(365).toString());body.put(field,"x".repeat(256));
   mvc.perform(post("/api/inventory/transactions").with(user("manager").roles("MANAGER")).contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().isBadRequest());
  }
  assertEquals(before,jdbc.queryForObject("select count(*) from stock_transactions",Long.class));
 }
 @TestFactory Stream<DynamicTest> everySellableProductSizeAsIs(){
  return coverage.coverage().stream().flatMap(p->p.sizes().stream().map(size->DynamicTest.dynamicTest("MENU "+p.name()+" "+size.size(),()->rollback(()->{
   assertEquals(RecipeCoverageService.Status.OK,size.status());
   var items=List.of(new OrderItemRequest(p.productId(),1,null,size.size(),null,null));
   try{orders.validateCart(CustomerOrder.OrderType.TAKEAWAY,null,items);}
   catch(IllegalStateException ex){assertTrue(ex.getMessage().contains("đối soát")||ex.getMessage().contains("thiếu")||ex.getMessage().contains("chỉ còn"));return;}
   Recipe recipe=recipes.findById(size.recipeId()).orElseThrow();
   Map<Long,BigDecimal> beforeBar=new HashMap<>(),beforeStorage=new HashMap<>();
   for(RecipeItem line:recipe.getItems()){Ingredient i=ingredients.findById(line.getIngredient().getId()).orElseThrow();beforeBar.put(i.getId(),i.getBarQuantity());beforeStorage.put(i.getId(),i.getQuantity());}
   BigDecimal revenue=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue();
   var order=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,"all-source-size-test",items,CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString()),"manager");
   for(RecipeItem line:recipe.getItems())eq(beforeBar.get(line.getIngredient().getId()),line.getIngredient().getBarQuantity());
   eq(revenue.add(order.total()),stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue());
   try{byte[] pdf=mvc.perform(get("/api/v1/invoices/"+order.id()+"/pdf").with(user("manager").roles("MANAGER"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();assertTrue(new String(pdf,0,5,java.nio.charset.StandardCharsets.US_ASCII).startsWith("%PDF-"));}
   catch(Exception ex){throw new RuntimeException(ex);}
   orders.updateStatus(order.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);
   for(RecipeItem line:recipe.getItems()){Ingredient i=line.getIngredient();eq(beforeBar.get(i.getId()).subtract(RecipeRules.perServing(line)),i.getBarQuantity());eq(beforeStorage.get(i.getId()),i.getQuantity());}
  }))));
 }
 @TestFactory Stream<DynamicTest> expiredSourceLotsStayBlockedEvenWithTestOnlyKnownPositions(){
  return ingredients.findAll().stream().filter(i->i.getNearestExpiryDate()!=null&&i.getNearestExpiryDate().isBefore(StatsService.today()))
   .map(source->DynamicTest.dynamicTest("EXPIRED "+source.getCode(),()->rollback(()->{
    // Hypothetical location only in test DB; expiry dates, statuses and quantities are never extended.
    jdbc.update("update inventory_batches set bar_remaining_quantity=0 where ingredient_id=?",source.getId());
    jdbc.update("update ingredients set bar_quantity=0 where id=?",source.getId());
    Ingredient i=ingredients.findById(source.getId()).orElseThrow();BigDecimal before=i.getQuantity();
    var failure=assertThrows(IllegalStateException.class,()->inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("0.001"),null,null,null)));
    assertTrue(failure.getMessage().contains("Lô còn hạn"));eq(before,i.getQuantity());
   })));
 }
}
