package vn.beanflow.coffee.service;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_reg_inventory_run_b",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="BEANFLOW_INVENTORY_TESTS",matches="true")
class InventoryWorkflowIntegrationTest {
 @Autowired JdbcTemplate jdbc;
 @Autowired jakarta.persistence.EntityManager entityManager;
 @Autowired IngredientRepository ingredients;
 @Autowired ProductRepository products;
 @Autowired RecipeRepository recipes;
 @Autowired EmployeeRepository employees;
 @Autowired InventoryService inventory;
 @Autowired OrderService orders;
 @Autowired MockMvc mvc;
 @Autowired StatsService stats;
 @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
 Ingredient ingredient; Product product; String tag;
 static BigDecimal n(String s){return new BigDecimal(s);}
 void eq(String s,BigDecimal actual){assertEquals(0,n(s).compareTo(actual));}
 Ingredient current(){return ingredients.findById(ingredient.getId()).orElseThrow();}
 long movements(String type){return jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=? and type=?",Long.class,ingredient.getId(),type);}
 @BeforeEach void fixture(){
  assertEquals("beanflow_reg_inventory_run_b",jdbc.queryForObject("select current_database()",String.class));
  // Only this disposable database: provide enough shared packaging for concurrent fixtures.
  jdbc.update("update ingredients set bar_quantity=1000000,stock_blocked=false,material_conversion_pending=false,nearest_expiry_date=null where code like 'SUP-%'");
  tag="inv"+UUID.randomUUID().toString().replace("-","").substring(0,12);
  ingredient=ingredients.save(Ingredient.builder().code(tag).name(tag).unit("kg").quantity(n("10")).minimumQuantity(n("0")).barQuantity(n("0")).barMinimumQuantity(n("0")).build());
  product=products.save(Product.builder().name(tag).category("Cà phê").price(n("10000")).sizePrices(new LinkedHashMap<>(Map.of("S",n("10000"),"M",n("15000"),"L",n("20000")))).sizeVolumes(new LinkedHashMap<>(Map.of("S",350,"M",500,"L",700))).active(true).build());
  employees.save(Employee.builder().username(tag).fullName(tag).password(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("local-test-only")).role(Employee.Role.MANAGER).active(true).build());
  for(String size:List.of("S","M","L")){
   Recipe r=new Recipe();r.setProduct(product);r.setSizeLabel(size);r.setActive(true);
   RecipeItem line=new RecipeItem();line.setRecipe(r);line.setIngredient(ingredient);line.setUnit("g");line.setQuantity(n(size.equals("S")?"50":size.equals("M")?"100":"150"));r.getItems().add(line);recipes.save(r);
  }
 }
 StockRequest transfer(String q){return new StockRequest(ingredient.getId(),StockTransaction.Type.OUT,n(q),null,null,null);}
 OrderResponse checkout(String size,int count){return orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(product.getId(),count,null,size,null,null)),CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString()),tag);}
 void complete(long id){orders.updateStatus(id,CustomerOrder.Status.PREPARING);orders.updateStatus(id,CustomerOrder.Status.COMPLETED);}
 long batch(String quantity,String bar,int days,String status){return jdbc.queryForObject("insert into inventory_batches(code,expires_at,initial_quantity,remaining_quantity,bar_remaining_quantity,received_at,status,unit,ingredient_id) values (?,current_date+?,?,?, ?,current_date,?,'kg',?) returning id",Long.class,UUID.randomUUID().toString(),days,n(quantity),n(quantity),n(bar),status,ingredient.getId());}
 @Test void exportAndShortageAreAtomic(){
  inventory.transact(transfer("2"));eq("8",current().getQuantity());eq("2",current().getBarQuantity());assertEquals(1,movements("OUT"));
  assertTrue(assertThrows(IllegalStateException.class,()->inventory.transact(transfer("9"))).getMessage().contains("thiếu 1"));
  eq("8",current().getQuantity());eq("2",current().getBarQuantity());assertEquals(1,movements("OUT"));
 }
 @Test void paymentReservesAndCompletionDeductsExactlyOnce(){
  inventory.transact(transfer("2"));var o=checkout("S",2);
  eq("2",current().getBarQuantity());eq("0.1",orders.reservedByOpenOrders().get(ingredient.getId()));assertEquals(0,movements("SALE"));
  complete(o.id());eq("8",current().getQuantity());eq("1.9",current().getBarQuantity());assertEquals(1,movements("SALE"));
  assertTrue(jdbc.queryForObject("select stock_deducted from customer_orders where id=?",Boolean.class,o.id()));
  orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);eq("1.9",current().getBarQuantity());assertEquals(1,movements("SALE"));
 }
 @Test void sizesUseDifferentGramRecipes(){
  inventory.transact(transfer("2"));for(String s:List.of("S","M","L"))complete(checkout(s,1).id());
  eq("1.7",current().getBarQuantity());eq("8",current().getQuantity());assertEquals(3,movements("SALE"));
 }
 @Test void paidReservationSurvivesRecipeChanges(){
  inventory.transact(transfer("2"));var o=checkout("S",2);
  jdbc.update("update recipe_items set quantity=500 where recipe_id in (select id from recipes where product_id=? and size_label='S')",product.getId());
  eq("0.1",orders.reservedByOpenOrders().get(ingredient.getId()));
  complete(o.id());eq("1.9",current().getBarQuantity());
 }
 @Test void parallelExportsDoNotLoseUpdates() throws Exception {
  ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
  Callable<Boolean> call=()->{start.await();try{inventory.transact(transfer("7"));return true;}catch(IllegalStateException ex){return false;}};
  try {var a=pool.submit(call);var b=pool.submit(call);start.countDown();assertEquals(1,(a.get(30,TimeUnit.SECONDS)?1:0)+(b.get(30,TimeUnit.SECONDS)?1:0));}
  finally {pool.shutdownNow();}
  eq("3",current().getQuantity());eq("7",current().getBarQuantity());assertEquals(1,movements("OUT"));
 }
 @Test void mixedLotsUseFefoAndNeverBlockedLots(){
  long expired=batch("2","0",-1,"AVAILABLE"),locked=batch("1","0",3,"LOCKED"),quarantined=batch("1","0",4,"QUARANTINED");
  long early=batch("2","0",5,"AVAILABLE"),late=batch("4","0",20,"AVAILABLE");
  jdbc.update("update ingredients set nearest_expiry_date=current_date-1 where id=?",ingredient.getId());
  assertThrows(IllegalStateException.class,()->inventory.transact(transfer("3")));
  eq("10",current().getQuantity());eq("0",current().getBarQuantity());
  for(long id:List.of(expired,locked,quarantined,early,late))eq("0",jdbc.queryForObject("select bar_remaining_quantity from inventory_batches where id=?",BigDecimal.class,id));
 }
 @Test void receiveCreatesLotAndUnknownPositionsFailClosed(){
  jdbc.update("update ingredients set quantity=0 where id=?",ingredient.getId());
  inventory.transact(new StockRequest(ingredient.getId(),StockTransaction.Type.IN,n("10"),StatsService.today().plusDays(5),"test supplier",null));
  jdbc.update("update ingredients set bar_quantity=null where id=?",ingredient.getId());
  entityManager.clear();
  inventory.transact(transfer("2"));eq("8",current().getQuantity());eq("2",current().getBarQuantity());assertEquals(1,movements("IN"));
  assertThrows(IllegalStateException.class,()->inventory.transact(transfer("9")));eq("8",current().getQuantity());eq("2",current().getBarQuantity());
 }
 @Test void transactionLogFailureRollsBackBothLocationsAndBatch(){
  batch("10","0",10,"AVAILABLE");
  jdbc.execute("create or replace function inventory_test_fail() returns trigger language plpgsql as $$ begin if NEW.note='inventory-test-failure' then raise exception 'forced test failure'; end if; return NEW; end $$");
  jdbc.execute("create trigger inventory_test_fail before insert on stock_transactions for each row execute function inventory_test_fail()");
  try {
   assertThrows(RuntimeException.class,()->inventory.transact(new StockRequest(ingredient.getId(),StockTransaction.Type.OUT,n("2"),null,null,"inventory-test-failure")));
   eq("10",current().getQuantity());eq("0",current().getBarQuantity());assertEquals(0,movements("OUT"));
   eq("0",jdbc.queryForObject("select sum(bar_remaining_quantity) from inventory_batches where ingredient_id=?",BigDecimal.class,ingredient.getId()));
  } finally {jdbc.execute("drop trigger inventory_test_fail on stock_transactions");jdbc.execute("drop function inventory_test_fail()");}
 }
 @Test void parallelPaymentsCannotOverReserve() throws Exception {
  inventory.transact(transfer("0.05"));
  ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
  Callable<Boolean> call=()->{start.await();try{checkout("S",1);return true;}catch(InsufficientIngredientException ex){return false;}};
  try {var a=pool.submit(call);var b=pool.submit(call);start.countDown();assertEquals(1,(a.get(30,TimeUnit.SECONDS)?1:0)+(b.get(30,TimeUnit.SECONDS)?1:0));}
  finally {pool.shutdownNow();}
  eq("0.05",current().getBarQuantity());eq("0.05",orders.reservedByOpenOrders().get(ingredient.getId()));
 }
 @Test void inventoryApiValidatesAndEnforcesRoles() throws Exception {
  String body="{\"ingredientId\":"+ingredient.getId()+",\"type\":\"OUT\",\"quantity\":2}";
  mvc.perform(post("/api/inventory/transactions").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
  mvc.perform(post("/api/inventory/transactions").with(user(tag).roles("BARISTA")).contentType("application/json").content(body.replace("OUT","IN"))).andExpect(status().isForbidden());
  mvc.perform(post("/api/inventory/transactions").session(vn.beanflow.coffee.SessionLogin.login(mvc,tag,"local-test-only")).header("X-BeanFlow-Request","1").contentType("application/json").content(body)).andExpect(status().isCreated());
  mvc.perform(post("/api/inventory/transactions").with(user(tag).roles("CASHIER")).contentType("application/json").content(body.replace(":2}",":0.0001}"))).andExpect(status().isBadRequest());
  mvc.perform(post("/api/inventory/transactions").with(user(tag).roles("MANAGER")).contentType("application/json").content(body.replace("OUT","SALE"))).andExpect(status().isBadRequest());
  eq("8",current().getQuantity());eq("2",current().getBarQuantity());assertEquals(1,movements("OUT"));
 }
 StatsService.Summary summary(){return stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));}
 @Test void cashRevenueUpdatesBeforeCompletionAndPdfIsValid() throws Exception {
  inventory.transact(transfer("2"));BigDecimal before=summary().current().revenue();
  var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(product.getId(),2,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,tag);
  var paid=orders.checkoutCash(request,tag);eq("20000",summary().current().revenue().subtract(before));eq("2",current().getBarQuantity());
  assertEquals(CustomerOrder.Status.PENDING,paid.status());assertEquals(paid.id(),orders.checkoutCash(request,tag).id());
  eq("20000",summary().current().revenue().subtract(before));
  var dashboard=json.readTree(mvc.perform(get("/api/dashboard").with(user(tag).roles("MANAGER"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  eq(summary().current().revenue().toPlainString(),dashboard.get("todayRevenue").decimalValue());
  byte[] pdf=mvc.perform(get("/api/v1/invoices/"+paid.id()+"/pdf").with(user(tag).roles("MANAGER"))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andReturn().getResponse().getContentAsByteArray();
  try(var doc=org.apache.pdfbox.Loader.loadPDF(pdf)){String text=new org.apache.pdfbox.text.PDFTextStripper().getText(doc);assertTrue(text.contains(tag));assertTrue(text.contains("350ml"));}
  complete(paid.id());eq("20000",summary().current().revenue().subtract(before));eq("1.9",current().getBarQuantity());
  var stock=summary().stock().stream().filter(s->s.id().equals(ingredient.getId())).findFirst().orElseThrow();eq("8",stock.storage());eq("1.9",stock.bar());
 }
 @Test void failedQrHasNoRevenueAndSuccessfulQrCountsOnce() throws Exception {
  inventory.transact(transfer("2"));BigDecimal before=summary().current().revenue();
  String cart="{\"cart\":{\"orderType\":\"TAKEAWAY\",\"items\":[{\"productId\":"+product.getId()+",\"quantity\":1,\"sizeLabel\":\"S\"}]},\"idempotencyKey\":\""+tag+"\"}";
  mvc.perform(post("/api/v1/payments/demo/create").with(user(tag).roles("CASHIER")).contentType("application/json").content(cart)).andExpect(status().isForbidden());
  eq(before.toPlainString(),summary().current().revenue());
  var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(product.getId(),1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,tag+"cash");
  var paid=orders.checkoutCash(request,tag);assertEquals(paid.id(),orders.checkoutCash(request,tag).id());
  eq("10000",summary().current().revenue().subtract(before));eq("2",current().getBarQuantity());assertEquals(0,movements("SALE"));
 }
 @Test void confirmedRefundAdjustsRevenueExactlyOnceAndCannotExceedPaidAmount() throws Exception {
  inventory.transact(transfer("2"));var o=checkout("S",1);BigDecimal before=summary().current().revenue();
  String path="/api/orders/"+o.id()+"/refunds";
  String body="{\"amount\":3000,\"idempotencyKey\":\""+tag+"\",\"reason\":\"Test confirmed cash refund\",\"confirmed\":true}";
  mvc.perform(post(path).with(user(tag).roles("CASHIER")).contentType("application/json").content(body)).andExpect(status().isForbidden());
  mvc.perform(post(path).with(user(tag).roles("MANAGER")).contentType("application/json").content(body.replace("true","false"))).andExpect(status().isBadRequest());
  for(int i=0;i<2;i++)mvc.perform(post(path).with(user(tag).roles("MANAGER")).contentType("application/json").content(body)).andExpect(status().isOk());
  eq("3000",before.subtract(summary().current().revenue()));
  eq(summary().current().revenue().toPlainString(),summary().series().stream().map(StatsService.SeriesPoint::revenue).reduce(BigDecimal.ZERO,BigDecimal::add));
  mvc.perform(post(path).with(user(tag).roles("MANAGER")).contentType("application/json").content(body.replace("3000","8000").replace(tag,tag+"over"))).andExpect(status().isBadRequest());
  eq("3000",before.subtract(summary().current().revenue()));eq("2",current().getBarQuantity());
 }
 @Test void reconcileKnownBatchLocationsUpdatesAggregateWithoutChangingTotal() throws Exception {
  long id=batch("10","0",10,"AVAILABLE");
  jdbc.update("update inventory_batches set bar_remaining_quantity=null where id=?",id);
  jdbc.update("update ingredients set bar_quantity=null where id=?",ingredient.getId());
  mvc.perform(put("/api/inventory/reconciliation/batches/"+id+"/position").with(user(tag).roles("MANAGER")).contentType("application/json")
   .content("{\"barQuantity\":2,\"expectedRemainingQuantity\":10,\"expectedBarQuantity\":null,\"confirmed\":true,\"note\":\"Test physical lot count\"}"))
   .andExpect(status().isGone());
  eq("10",current().getQuantity());assertNull(current().getBarQuantity());
  assertNull(jdbc.queryForObject("select bar_remaining_quantity from inventory_batches where id=?",BigDecimal.class,id));
 }
}
