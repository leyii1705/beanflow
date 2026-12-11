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

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_reg_aggregate_run_b",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@AutoConfigureMockMvc @EnabledIfEnvironmentVariable(named="BEANFLOW_AGGREGATE_TESTS",matches="true")
class AggregateInventoryIntegrationTest {
 @Autowired IngredientRepository ingredients;@Autowired ProductRepository products;@Autowired RecipeRepository recipes;
 @Autowired InventoryService inventory;@Autowired OrderService orders;@Autowired StatsService stats;
 @Autowired JdbcTemplate jdbc;@Autowired PlatformTransactionManager tm;@Autowired DatabaseSafety safety;
 @Autowired org.springframework.test.web.servlet.MockMvc mvc;@Autowired com.fasterxml.jackson.databind.ObjectMapper json;
 @Autowired RefundService refunds;
 static BigDecimal n(String s){return new BigDecimal(s);} void eq(String s,BigDecimal actual){assertEquals(0,n(s).compareTo(actual));}
 void rollback(Runnable run){new TransactionTemplate(tm).executeWithoutResult(status->{try{assertEquals("beanflow_reg_aggregate_run_b",jdbc.queryForObject("select current_database()",String.class));run.run();}finally{status.setRollbackOnly();}});}
 BigDecimal revenue(){return stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue();}
 @TestFactory Stream<DynamicTest> everySourceIngredient(){return ingredients.findAll().stream().map(original->DynamicTest.dynamicTest("SOURCE "+original.getCode(),()->rollback(()->{
  Ingredient i=ingredients.findById(original.getId()).orElseThrow();BigDecimal storage=i.getQuantity(),bar=i.getBarQuantity();
  BigDecimal transfer = SupplyRules.isSupply(i) ? BigDecimal.ONE : n("0.001");
  boolean valid=!i.isMaterialConversionPending()&&!i.isStockBlocked()&&bar!=null&&storage!=null&&storage.compareTo(transfer)>=0&&(i.getNearestExpiryDate()==null||!i.getNearestExpiryDate().isBefore(StatsService.today()));
  if(valid){inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,transfer,null,null,"aggregate source test"));assertEquals(0,storage.subtract(transfer).compareTo(i.getQuantity()));assertEquals(0,bar.add(transfer).compareTo(i.getBarQuantity()));}
  else {var ex=assertThrows(IllegalStateException.class,()->inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,transfer,null,null,null)));assertFalse(ex.getMessage().contains("lô"));assertEquals(storage,i.getQuantity());assertEquals(bar,i.getBarQuantity());}
 })));}
 @TestFactory Stream<DynamicTest> everyIngredientUnitSupportsImportExportRecipeAndRevenue(){return ingredients.findAll().stream().map(original->DynamicTest.dynamicTest("UNIT "+original.getCode(),()->rollback(()->{
  String tag="agg"+UUID.randomUUID().toString().substring(0,8);String unit=original.getUnit();
  Ingredient i=ingredients.saveAndFlush(Ingredient.builder().code(tag).name(tag).unit(unit).quantity(n("0")).minimumQuantity(n("0")).barQuantity(n("0")).barMinimumQuantity(n("0")).build());
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("10"),StatsService.today().plusDays(20),null,tag));
  boolean count=List.of("cai","phan","mieng").contains(UnitConverter.normalize(unit));String transfer=count?"6":"2";
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n(transfer),null,null,tag));eq(count?"4":"8",i.getQuantity());eq(transfer,i.getBarQuantity());
  Product p=products.saveAndFlush(Product.builder().name(tag).category("Cà phê").price(n("10000")).active(true).sizePrices(new LinkedHashMap<>(Map.of("S",n("10000"),"M",n("15000"),"L",n("20000")))).sizeVolumes(new LinkedHashMap<>(Map.of("S",350,"M",500,"L",700))).build());
  int index=0;for(String size:List.of("S","M","L")){
   index++;Recipe r=new Recipe();r.setProduct(p);r.setSizeLabel(size);r.setActive(true);RecipeItem line=new RecipeItem();line.setRecipe(r);line.setIngredient(i);
   boolean mass=UnitConverter.normalize(unit).equals("kg"),volume=List.of("lit","hop (1 lit)").contains(UnitConverter.normalize(unit));
   line.setUnit(mass?"g":volume?"ml":unit);line.setQuantity(count?BigDecimal.valueOf(index):mass||volume?BigDecimal.valueOf(50L*index):n("0.05").multiply(BigDecimal.valueOf(index)));r.getItems().add(line);recipes.saveAndFlush(r);
   BigDecimal beforeBar=i.getBarQuantity(),beforeRevenue=revenue();String key=tag+size;
   CheckoutRequest request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,tag,List.of(new OrderItemRequest(p.getId(),1,null,size,null,null)),CustomerOrder.PaymentMethod.CASH,key);
   var o=orders.checkoutCash(request,"manager");assertEquals(o.id(),orders.checkoutCash(request,"manager").id());assertEquals(beforeBar,i.getBarQuantity());assertEquals(0,beforeRevenue.add(o.total()).compareTo(revenue()));
   orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);
   assertEquals(0,beforeBar.subtract(RecipeRules.perServing(line)).compareTo(i.getBarQuantity()));
   orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);
   assertEquals(0,beforeBar.subtract(RecipeRules.perServing(line)).compareTo(i.getBarQuantity()));
  }
  eq(count?"0":"1.7",i.getBarQuantity());assertEquals(3,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=? and type='SALE'",Integer.class,i.getId()));
 })));}
 Map<String,Object> config(long id,String unit){Ingredient i=ingredients.findById(id).orElseThrow();Map<String,Object> body=new LinkedHashMap<>();body.put("unit",unit);body.put("expectedUnit",i.getUnit());body.put("expectedStorage",i.getQuantity());body.put("expectedBar",i.getBarQuantity());body.put("note","Confirmed TEST configuration, not a production measurement");body.put("confirmed",true);return body;}
 void putConfig(long id,Map<String,Object> body,int status){try{mvc.perform(put("/api/inventory/ingredients/"+id+"/configuration").with(user("manager").roles("MANAGER")).contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().is(status));}catch(Exception ex){throw new RuntimeException(ex);}}
 List<Map<String,Object>> doses(long id,boolean peach){return jdbc.queryForList("select ri.id,r.size_label,p.name from recipe_items ri join recipes r on r.id=ri.recipe_id join products p on p.id=r.product_id where ri.ingredient_id=? and r.active",id).stream().map(row->{String size=(String)row.get("size_label");boolean tea=((String)row.get("name")).startsWith("Trà");int q=peach?size.equals("S")?1:size.equals("L")?3:2:size.equals("S")?tea?15:10:size.equals("L")?tea?25:20:tea?20:15;return Map.<String,Object>of("recipeItemId",row.get("id"),"quantity",q);}).toList();}
 @Test void peachPackageConvertsExactlyAndPreservesArchivedLots(){rollback(()->{
  Ingredient fixture=ingredients.findByCode("DAO").orElseThrow();
  fixture.setUnit("hộp");fixture.setQuantity(n("4"));fixture.setBarQuantity(null);fixture.setPackageUnit(null);fixture.setUnitsPerPackage(null);
  ingredients.saveAndFlush(fixture);
  String archived=jdbc.queryForObject("select to_jsonb(b)::text from inventory_batches b where ingredient_id=3",String.class);
  Map<String,Object> body=config(3,"miếng");body.put("packageUnit","hộp");body.put("unitsPerPackage",10);body.put("recipes",doses(3,true));putConfig(3,body,200);
  Ingredient i=ingredients.findById(3L).orElseThrow();eq("40",i.getQuantity());assertNull(i.getBarQuantity());assertFalse(i.isRecipeConfigurationRequired());
  assertEquals(archived,jdbc.queryForObject("select to_jsonb(b)::text from inventory_batches b where ingredient_id=3",String.class));
  jdbc.update("update ingredients set bar_quantity=0 where id=3");i.setBarQuantity(n("0"));
  inventory.transact(new StockRequest(3L,StockTransaction.Type.IN,n("1"),StatsService.today().plusDays(20),null,null,"hộp"));eq("50",i.getQuantity());
  inventory.transact(new StockRequest(3L,StockTransaction.Type.OUT,n("0.1"),null,null,null,"hộp"));eq("49",i.getQuantity());eq("1",i.getBarQuantity());
  for(var line:recipes.findByActiveTrue().stream().flatMap(r->r.getItems().stream()).filter(l->l.getIngredient().getId().equals(3L)).toList())assertEquals("miếng",line.getUnit());
 });}
 @Test void unitChangeConvertsBalancesReservationsAndKeepsHistoricalUnit(){rollback(()->{
  var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(1L,1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString());var order=orders.checkoutCash(request,"manager");
  Ingredient i=ingredients.findById(1L).orElseThrow();BigDecimal old=i.getQuantity(),bar=i.getBarQuantity();
  putConfig(1,config(1,"g"),200);assertEquals("g",i.getUnit());assertEquals(0,old.multiply(n("1000")).compareTo(i.getQuantity()));assertEquals(0,bar.multiply(n("1000")).compareTo(i.getBarQuantity()));
  eq("25",jdbc.queryForObject("select quantity from inventory_order_reservations where order_id=? and ingredient_id=1",BigDecimal.class,order.id()));
  assertEquals("kg",jdbc.queryForObject("select unit_snapshot from stock_transactions where id=1",String.class));
  orders.updateStatus(order.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(order.id(),CustomerOrder.Status.COMPLETED);assertEquals(0,bar.multiply(n("1000")).subtract(n("25")).compareTo(i.getBarQuantity()));
 });}
 @Test void syrupNeverConvertsSolidSugarByGuess(){rollback(()->{
  Ingredient i=ingredients.findByCode("DUONG").orElseThrow();
  i.setName("Syrup đường");i.setQuantity(n("25"));i.setUnit("kg");i.setMaterialConversionPending(true);ingredients.saveAndFlush(i);
  Map<String,Object> body=config(i.getId(),"ml");body.put("recipes",doses(i.getId(),false));putConfig(i.getId(),body,400);eq("25",i.getQuantity());assertEquals("kg",i.getUnit());
 });}
 @Test void explicitTestMaterialReconciliationRequiresCountsExpiryAndEveryRecipe(){rollback(()->{
  Map<String,Object> body=config(6,"ml");body.put("materialChangeConfirmed",true);body.put("actualStorage",1000);body.put("actualBar",500);body.put("actualMinimum",100);body.put("expiryDate",StatsService.today().plusDays(5).toString());body.put("recipes",doses(6,false));putConfig(6,body,200);
  Ingredient i=ingredients.findById(6L).orElseThrow();assertEquals("ml",i.getUnit());eq("1000",i.getQuantity());eq("500",i.getBarQuantity());assertFalse(i.isMaterialConversionPending());
 });}
 @Test void operationalFlowWorksWhenArchivedLotTableIsRenamed(){rollback(()->{
  jdbc.execute("alter table inventory_batches rename to archived_batches_during_test");
  inventory.transact(new StockRequest(1L,StockTransaction.Type.IN,n("0.1"),StatsService.today().plusDays(10),null,null));
  inventory.transact(new StockRequest(1L,StockTransaction.Type.OUT,n("0.001"),null,null,null));
  var o=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(1L,1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString()),"manager");orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);
  try{mvc.perform(get("/api/inventory/reconciliation/batches").with(user("manager").roles("MANAGER"))).andExpect(status().isGone());mvc.perform(get("/api/v1/invoices/"+o.id()+"/pdf").with(user("manager").roles("MANAGER"))).andExpect(status().isOk());}catch(Exception ex){throw new RuntimeException(ex);}
 });}
 @Test void aggregateExpiryAndQualityHoldStillBlockExpiredStock(){rollback(()->{
  for(String code:List.of("SUA-TUOI","TIRAMISU","CROISSANT")){
   Ingredient i=ingredients.findByCode(code).orElseThrow();
   i.setNearestExpiryDate(StatsService.today().minusDays(1));
   assertThrows(IllegalStateException.class,()->safety.requireUsable(i));
  }
 });}
 @TestFactory Stream<DynamicTest> everyActualRecipeAndSize(){return recipes.findByActiveTrue().stream().map(original->DynamicTest.dynamicTest("RECIPE "+original.getId(),()->rollback(()->{
  Map<String,Object> peach=config(3,"miếng");peach.put("packageUnit","hộp");peach.put("unitsPerPackage",10);peach.put("recipes",doses(3,true));putConfig(3,peach,200);
  Map<String,Object> syrup=config(6,"ml");syrup.put("materialChangeConfirmed",true);syrup.put("actualStorage",1000);syrup.put("actualBar",500);syrup.put("actualMinimum",100);syrup.put("expiryDate",StatsService.today().plusDays(5).toString());syrup.put("recipes",doses(6,false));putConfig(6,syrup,200);
  // Explicit test-only availability; no production expiry or balance is changed.
  jdbc.update("update ingredients set bar_quantity=100000,nearest_expiry_date=?,stock_blocked=false",StatsService.today().plusDays(20));
  Recipe r=recipes.findById(original.getId()).orElseThrow();
  for(RecipeItem line:r.getItems())safety.refreshLockedIngredient(line.getIngredient());
  assertTrue(RecipeRules.problems(r).isEmpty(),RecipeRules.problems(r).toString());
  for(RecipeItem line:r.getItems())assertTrue(RecipeRules.perServing(line).signum()>0);
  if("DEFAULT".equals(r.getSizeLabel())&&!r.getProduct().getSizePrices().isEmpty())return; // reference formula, not a sellable size
  Map<Long,BigDecimal> needed=new HashMap<>();for(RecipeItem line:r.getItems())needed.put(line.getIngredient().getId(),RecipeRules.perServing(line));
  var o=orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(r.getProduct().getId(),1,null,r.getSizeLabel(),null,null)),CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString()),"manager");
  orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);
  for(var entry:needed.entrySet())assertEquals(0,n("100000").subtract(entry.getValue()).compareTo(ingredients.findById(entry.getKey()).orElseThrow().getBarQuantity()));
 })));}
 @Test @org.springframework.security.test.context.support.WithMockUser(username="manager",roles="MANAGER")
 void cashDuplicateAndRefundAccounting(){rollback(()->{
  var items=List.of(new OrderItemRequest(1L,1,null,"S",null,null));
  BigDecimal before=revenue(),bar=ingredients.findById(1L).orElseThrow().getBarQuantity();
  var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,items,CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString());
  var paid=orders.checkoutCash(request,"manager");
  assertEquals(0,before.add(n("32000")).compareTo(revenue()));assertEquals(bar,ingredients.findById(1L).orElseThrow().getBarQuantity());
  assertEquals(paid.id(),orders.checkoutCash(request,"manager").id());assertEquals(0,before.add(n("32000")).compareTo(revenue()));
  String key=UUID.randomUUID().toString();var refund=refunds.record(paid.id(),n("10000"),key,"Test refund","manager");assertEquals(refund.id(),refunds.record(paid.id(),n("10000"),key,"Test refund","manager").id());assertEquals(0,before.add(n("22000")).compareTo(revenue()));assertEquals(bar,ingredients.findById(1L).orElseThrow().getBarQuantity());
  assertThrows(IllegalArgumentException.class,()->refunds.record(paid.id(),n("22001"),UUID.randomUUID().toString(),"Too much","manager"));
 });}
}
