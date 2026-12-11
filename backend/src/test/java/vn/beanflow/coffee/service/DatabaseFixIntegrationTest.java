package vn.beanflow.coffee.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real PostgreSQL, isolated restored DB only. No writes are permitted against beanflow. */
@SpringBootTest(properties={
 "spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_fix_restore_20261114",
 "spring.jpa.hibernate.ddl-auto=validate", "app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false",
 "app.ai.gemini.api-key=local-test-key"})
@AutoConfigureMockMvc
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="BEANFLOW_DB_FIX_TESTS", matches="true")
class DatabaseFixIntegrationTest {
 @Autowired JdbcTemplate jdbc;
 @Autowired IngredientRepository ingredients;
 @Autowired ProductRepository products;
 @Autowired RecipeRepository recipes;
 @Autowired EmployeeRepository employees;
 @Autowired InventoryService inventory;
 @Autowired OrderService orders;
 @Autowired StatsService stats;
 @Autowired AiAssistantService ai;
 @Autowired PlatformTransactionManager tm;
 @Autowired MockMvc mvc;
 @Autowired ObjectMapper json;

 static BigDecimal n(String s){return new BigDecimal(s);}
 void eq(String expected, BigDecimal actual){assertEquals(0,n(expected).compareTo(actual));}
 void assertTarget(){assertEquals("beanflow_fix_restore_20261114",jdbc.queryForObject("select current_database()",String.class));}
 <T> List<T> parallel(Callable<T> a,Callable<T> b) throws Exception {
  ExecutorService pool=Executors.newFixedThreadPool(2);
  CountDownLatch start=new CountDownLatch(1);
  try {
   Future<T> x=pool.submit(()->{start.await();return a.call();});
   Future<T> y=pool.submit(()->{start.await();return b.call();});start.countDown();
   return List.of(x.get(30,TimeUnit.SECONDS),y.get(30,TimeUnit.SECONDS));
  } finally {pool.shutdownNow();}
 }

 @Test void fullWorkflowAndConcurrency() throws Exception {
  assertTarget();
  String tag="fix"+UUID.randomUUID().toString().replace("-","").substring(0,12);
  Employee employee=employees.save(Employee.builder().fullName("DB fix test").username(tag)
    .password(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(UUID.randomUUID().toString()))
    .role(Employee.Role.MANAGER).active(true).build());
  Ingredient ingredient=ingredients.save(Ingredient.builder().code(tag).name("Test ingredient "+tag).unit("kg")
    .quantity(n("0")).minimumQuantity(n("0")).barQuantity(n("0")).barMinimumQuantity(n("0")).build());
  Product p=products.save(Product.builder().name("Test drink "+tag).category("Cà phê").price(n("10000"))
    .sizePrices(new LinkedHashMap<>(Map.of("S",n("10000"),"M",n("15000"),"L",n("20000"))))
    .sizeVolumes(new LinkedHashMap<>(Map.of("S",350,"M",500,"L",700))).active(true).build());
  for(String size:List.of("S","M","L")) {
   Recipe r=new Recipe();r.setProduct(p);r.setSizeLabel(size);r.setActive(true);
   RecipeItem line=new RecipeItem();line.setRecipe(r);line.setIngredient(ingredient);line.setUnit("kg");
   line.setQuantity(n(size.equals("S")?"0.1":size.equals("M")?"0.2":"0.3"));r.getItems().add(line);recipes.save(r);
  }
  inventory.transact(new StockRequest(ingredient.getId(),StockTransaction.Type.IN,n("10"),null,null,"test only"));
  inventory.transact(new StockRequest(ingredient.getId(),StockTransaction.Type.OUT,n("2"),null,null,"test only"));
  eq("8",ingredients.findById(ingredient.getId()).orElseThrow().getQuantity());
  eq("2",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  var before=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));
  List<Long> sold=new ArrayList<>();
  for(String size:List.of("S","M","L")) {
   CheckoutRequest request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,
    List.of(new OrderItemRequest(p.getId(),1,null,size,null,null)),CustomerOrder.PaymentMethod.CASH,tag+size);
   OrderResponse order=orders.checkoutCash(request,tag);sold.add(order.id());
   assertEquals(order.id(),orders.checkoutCash(request,tag).id());
   assertEquals(size,order.items().get(0).sizeLabel());
   assertEquals(Map.of("S",350,"M",500,"L",700).get(size),order.items().get(0).volumeMl());
  }
  // Thanh toán KHÔNG trừ khu pha chế (chỉ giữ chỗ 0.1+0.2+0.3).
  eq("2",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  CheckoutRequest repeated=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,
   List.of(new OrderItemRequest(p.getId(),1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,tag+"concurrent");
  var duplicates=parallel(()->orders.checkoutCash(repeated,tag),()->orders.checkoutCash(repeated,tag));
  assertEquals(duplicates.get(0).id(),duplicates.get(1).id());
  eq("2",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  CartRequest cart=new CartRequest(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(p.getId(),1,null,"S",null,null)));
  Long fifth=orders.checkoutCash(new CheckoutRequest(cart.orderType(),null,cart.items(),CustomerOrder.PaymentMethod.CASH,tag+"fifth"),tag).id();
  eq("2",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  eq("8",ingredients.findById(ingredient.getId()).orElseThrow().getQuantity());
  assertEquals(0,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=? and type='SALE'",Integer.class,ingredient.getId()));
  // Giữ chỗ 0.8 (S,M,L,S,S) → có thể dùng 1.2; giỏ 5 ly L cần 1.5 → bị chặn trước khi thanh toán.
  assertThrows(InsufficientIngredientException.class,()->orders.validateCart(CustomerOrder.OrderType.TAKEAWAY,null,
   List.of(new OrderItemRequest(p.getId(),5,null,"L",null,null))));
  assertEquals(0,jdbc.queryForObject("select count(*) from (select order_id,ingredient_id from stock_transactions where type='SALE' group by 1,2 having count(*)>1) x",Integer.class));
  byte[] pdf=mvc.perform(get("/api/v1/invoices/"+sold.get(0)+"/pdf").with(user(tag).roles("MANAGER")))
    .andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andReturn().getResponse().getContentAsByteArray();
  assertTrue(new String(pdf,0,5,StandardCharsets.US_ASCII).startsWith("%PDF"));
  try(var doc=org.apache.pdfbox.Loader.loadPDF(pdf)) {String text=new org.apache.pdfbox.text.PDFTextStripper().getText(doc);assertTrue(text.contains("350ml"));}
  assertThrows(IllegalStateException.class,()->orders.updateStatus(sold.get(0),CustomerOrder.Status.CANCELLED));
  assertThrows(IllegalStateException.class,()->orders.updateStatus(sold.get(0),CustomerOrder.Status.COMPLETED));
  orders.updateStatus(sold.get(0),CustomerOrder.Status.PREPARING);
  // Hoàn thành đồng thời 2 lần: đúng 1 lần thành công, trừ đúng 0.1 (size S).
  Callable<Boolean> complete=()->{try{orders.updateStatus(sold.get(0),CustomerOrder.Status.COMPLETED);return true;}catch(Exception e){return false;}};
  assertEquals(1,parallel(complete,complete).stream().filter(Boolean::booleanValue).count());
  eq("1.9",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  assertEquals(1,jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=? and type='SALE'",Integer.class,ingredient.getId()));
  var after=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));
  assertEquals(5,after.current().orderCount()-before.current().orderCount());
  assertEquals(5,after.current().itemsSold()-before.current().itemsSold());
  eq("65000",after.current().revenue().subtract(before.current().revenue()));
  assertFalse(after.costComplete());assertNull(after.profit());
  mvc.perform(get("/api/reports/summary").with(user(tag).roles("MANAGER"))).andExpect(status().isOk())
    .andExpect(jsonPath("$.current.orderCount").value(after.current().orderCount()));
  mvc.perform(get("/api/dashboard").with(user(tag).roles("MANAGER"))).andExpect(status().isOk());
  var aiContext=ai.buildContext("Hôm nay",new StatsService.Viewer(Employee.Role.MANAGER));
  String expectedRevenue=after.current().revenue().toPlainString();
  assertTrue(json.writeValueAsString(aiContext).contains(expectedRevenue));
  AtomicReference<String> sent=new AtomicReference<>();
  HttpServer stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  stub.createContext("/",exchange->{sent.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
   byte[] body="{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Kiểm thử AI thành công\"}]}}]}".getBytes(StandardCharsets.UTF_8);
   exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();});
  stub.start();
  try {
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"baseUrl","http://127.0.0.1:"+stub.getAddress().getPort());
   assertTrue(ai.directAnswer("Doanh thu hôm nay?",new StatsService.Viewer(Employee.Role.MANAGER)).contains("Doanh thu"));
   assertEquals("OK",ai.chat(employee,"Phân tích doanh thu hôm nay?").answer().status());
   assertNotNull(sent.get());assertTrue(sent.get().contains(expectedRevenue));assertEquals(2,ai.history(tag).size());
  } finally {stub.stop(0);}
  // Hoàn thành các đơn còn lại (M,L,S,S) để không còn giữ chỗ trước bài test tranh chấp.
  jdbc.update("update ingredients set bar_quantity=10 where id=?",ingredient.getId());
  for(Long id:List.of(sold.get(1),sold.get(2),duplicates.get(0).id(),fifth)) {
   orders.updateStatus(id,CustomerOrder.Status.PREPARING);orders.updateStatus(id,CustomerOrder.Status.COMPLETED);
  }
  eq("9.3",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  // Competing distinct orders with only one serving: exactly one commits (giữ chỗ, không trừ).
  jdbc.update("update ingredients set bar_quantity=0.1 where id=?",ingredient.getId());
  Callable<Boolean> raceA=()->tryCheckout(p.getId(),tag,"race-a");
  Callable<Boolean> raceB=()->tryCheckout(p.getId(),tag,"race-b");
  assertEquals(1,parallel(raceA,raceB).stream().filter(Boolean::booleanValue).count());
  eq("0.1",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  jdbc.update("update ingredients set bar_quantity=null where id=?",ingredient.getId());
  assertThrows(IllegalStateException.class,()->orders.validateCart(cart.orderType(),null,cart.items()));
  // Khu pha chế chưa thiết lập (NULL): xuất kho khởi tạo từ 0 + lượng xuất.
  inventory.transact(new StockRequest(ingredient.getId(),StockTransaction.Type.OUT,n("1"),null,null,null));
  eq("1",ingredients.findById(ingredient.getId()).orElseThrow().getBarQuantity());
  jdbc.update("update ingredients set bar_quantity=1,nearest_expiry_date=null where id=?",ingredient.getId());
  jdbc.update("insert into inventory_batches(code,expires_at,initial_quantity,remaining_quantity,received_at,status,unit,ingredient_id) values (?,current_date+10,1,1,current_date,'QUARANTINED','kg',?)",tag,ingredient.getId());
  assertTrue(assertThrows(IllegalStateException.class,()->orders.validateCart(cart.orderType(),null,cart.items())).getMessage().contains("cách ly"));
  jdbc.update("update ingredients set bar_quantity=1,nearest_expiry_date=current_date-1 where id=?",ingredient.getId());
  assertThrows(IllegalStateException.class,()->orders.validateCart(cart.orderType(),null,cart.items()));
  // All original paid legacy orders are still unknown, and sizes remain unknown.
  assertEquals(7,jdbc.queryForObject("select count(*) from customer_orders where id in (1,4,5,6,7,8,9) and stock_deducted is null",Integer.class));
  assertEquals(9,jdbc.queryForObject("select count(*) from order_items where id<=9 and size_label is null and volume_ml is null and product_name_snapshot is null",Integer.class));
 }
 @Test void migrationRerunPreservesRowsAndConstraintRejectsDuplicateRecipe() {
  assertTarget();
  var before=jdbc.queryForList("select id,quantity,bar_quantity,unit_cost from ingredients order by id");
  var ordersBefore=jdbc.queryForList("select * from customer_orders order by id");
  var populator=new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(new org.springframework.core.io.ClassPathResource("db/beanflow-upgrade.sql"));
  populator.setSeparator(";;");populator.setSqlScriptEncoding("UTF-8");populator.execute(Objects.requireNonNull(jdbc.getDataSource()));
  assertEquals(before,jdbc.queryForList("select id,quantity,bar_quantity,unit_cost from ingredients order by id"));
  assertEquals(ordersBefore,jdbc.queryForList("select * from customer_orders order by id"));
  assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update(
    "insert into recipes(active,size_label,version,product_id) select true,size_label,version+10000,product_id from recipes where active order by id limit 1"));
 }
 @Test void managerCanSetInitialBarWithoutDocumentsAndMovementsStaySeparate() throws Exception {
  assertTarget();
  String tag="init"+UUID.randomUUID().toString().substring(0,8);
  Ingredient i=ingredients.save(Ingredient.builder().code(tag).name(tag).unit("kg")
   .quantity(n("10")).minimumQuantity(n("0")).barQuantity(null).barMinimumQuantity(null).build());
  String path="/api/inventory/reconciliation/ingredients/"+i.getId()+"/count";
  String body="{\"barQuantity\":1,\"barMinimumQuantity\":0,\"expectedBarQuantity\":null,\"expectedBarMinimumQuantity\":null,\"confirmed\":true}";
  mvc.perform(put(path).with(user("cashier").roles("CASHIER")).contentType("application/json").content(body)).andExpect(status().isForbidden());
  mvc.perform(put(path).with(user("manager").roles("MANAGER")).contentType("application/json").content(body))
   .andExpect(status().isOk()).andExpect(jsonPath("$.barQuantity").value(1));
  mvc.perform(put(path).with(user("manager").roles("MANAGER")).contentType("application/json").content(body)).andExpect(status().isConflict());
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("3"),null,null,null));
  inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("2"),null,null,null));
  eq("11",ingredients.findById(i.getId()).orElseThrow().getQuantity());
  eq("3",ingredients.findById(i.getId()).orElseThrow().getBarQuantity());
  var summary=stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER));
  var movement=summary.stockMovements().stream().filter(m->m.name().equals(tag)).findFirst().orElseThrow();
  eq("3",movement.received());eq("2",movement.transferred());
  assertNull(stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.SERVER)).stockMovements());
  mvc.perform(get("/api/ai/history")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/ai/history").with(user(tag).roles("SERVER"))).andExpect(status().isOk()).andExpect(content().json("[]"));
 }
 @Test void realHeaderLoginAndAiProviderFailure() throws Exception {
  assertTarget();
  String tag="web"+UUID.randomUUID().toString().substring(0,8);
  String password="BeanFlow-local-test-2026!";
  Employee employee=employees.save(Employee.builder().username(tag).fullName("Local test only")
   .password(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password))
   .role(Employee.Role.MANAGER).active(true).build());
  mvc.perform(get("/api/auth/me").session(vn.beanflow.coffee.SessionLogin.login(mvc,tag,password))).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("MANAGER"));
  vn.beanflow.coffee.SessionLogin.attempt(mvc,tag,"wrong").andExpect(status().isUnauthorized());
  HttpServer stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  stub.createContext("/",exchange->{exchange.getRequestBody().readAllBytes();exchange.sendResponseHeaders(429,-1);exchange.close();});
  Object old=org.springframework.test.util.ReflectionTestUtils.getField(ai,"baseUrl");
  stub.start();
  try {
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"baseUrl","http://127.0.0.1:"+stub.getAddress().getPort());
   var result=ai.chat(employee,"Doanh thu?");
   assertEquals("ERROR",result.answer().status());assertEquals("ERROR",result.question().status());
   assertEquals(2,ai.history(tag).size());
  } finally {stub.stop(0);org.springframework.test.util.ReflectionTestUtils.setField(ai,"baseUrl",old);}
 }
 boolean tryCheckout(Long product,String tag,String key) {
  try {orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,null,
   List.of(new OrderItemRequest(product,1,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,tag+key),tag);return true;}
  catch(InsufficientIngredientException e){return false;}
 }
 @Test void crudThroughHttpAndFourRolePermissions() throws Exception {
  assertTarget();
  String tag="crud"+UUID.randomUUID().toString().substring(0,8);
  for(Employee.Role role:Employee.Role.values()) {
   Employee e=employees.save(Employee.builder().username(tag+role).fullName(tag).password("unused-fixture").role(role).active(true).build());
   var principal=user(e.getUsername()).roles(role.name());
   mvc.perform(get("/api/products").with(principal)).andExpect(status().isOk());
   mvc.perform(get("/api/orders").with(principal)).andExpect(status().isOk());
   mvc.perform(get("/api/reports/summary").with(principal)).andExpect(status().isOk());
   mvc.perform(get("/api/ai/history").with(principal)).andExpect(status().isOk()).andExpect(content().json("[]"));
   mvc.perform(get("/api/employees").with(principal)).andExpect(status().is(role==Employee.Role.MANAGER?200:403));
   mvc.perform(get("/api/inventory").with(principal)).andExpect(status().is(role==Employee.Role.MANAGER||role==Employee.Role.CASHIER?200:403));
   if(role!=Employee.Role.MANAGER) {
    mvc.perform(post("/api/products").with(principal).contentType("application/json").content("{}")).andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/recipes").with(principal).contentType("application/json").content("{\"productId\":1,\"sizeLabel\":\"S\",\"items\":[{\"ingredientId\":1,\"quantity\":1}]}")).andExpect(status().isForbidden());
   }
   if(role==Employee.Role.BARISTA||role==Employee.Role.SERVER)
    mvc.perform(post("/api/orders/checkout").with(principal).contentType("application/json").content("{}")).andExpect(status().isForbidden());
  }
  var manager=user(tag+"MANAGER").roles("MANAGER");
  String employeeBody=json.writeValueAsString(Map.of("fullName",tag,"username",tag+"staff","password","local-test-only","role","CASHIER","active",true));
  var employee=json.readTree(mvc.perform(post("/api/employees").with(manager).contentType("application/json").content(employeeBody)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
  assertFalse(employee.has("password"));long eid=employee.path("id").asLong();
  mvc.perform(put("/api/employees/"+eid).with(manager).contentType("application/json").content("{\"fullName\":\"\",\"username\":\"\",\"active\":true}")).andExpect(status().isBadRequest());
  String oldPassword=employees.findById(eid).orElseThrow().getPassword();
  mvc.perform(put("/api/employees/"+eid).with(manager).contentType("application/json").content(json.writeValueAsString(Map.of("fullName",tag+" updated","username",tag+"staff","role","BARISTA","active",true)))).andExpect(status().isOk());
  assertEquals(oldPassword,employees.findById(eid).orElseThrow().getPassword());
  mvc.perform(delete("/api/employees/"+eid).with(manager)).andExpect(status().isNoContent());assertFalse(employees.findById(eid).orElseThrow().isActive());
  String ingredientBody=json.writeValueAsString(Map.of("code",tag,"name",tag,"unit","kg","quantity",0,"minimumQuantity",0));
  var ingredient=json.readTree(mvc.perform(post("/api/inventory/ingredients").with(manager).contentType("application/json").content(ingredientBody)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());long iid=ingredient.path("id").asLong();
  String productBody=json.writeValueAsString(Map.of("name",tag,"category","Cà phê","price",10000,"active",true));
  var product=json.readTree(mvc.perform(post("/api/products").with(manager).contentType("application/json").content(productBody)).andExpect(status().isCreated()).andExpect(jsonPath("$.sizeVolumes.S").value(350)).andExpect(jsonPath("$.sizeVolumes.M").value(500)).andExpect(jsonPath("$.sizeVolumes.L").value(700)).andReturn().getResponse().getContentAsString());long pid=product.path("id").asLong();
  mvc.perform(put("/api/products/"+pid).with(manager).contentType("application/json").content(productBody.replace("10000","12000"))).andExpect(status().isOk()).andExpect(jsonPath("$.price").value(12000));
  for(String size:List.of("S","M","L")) {
   String body=json.writeValueAsString(Map.of("productId",pid,"sizeLabel",size,"items",List.of(Map.of("ingredientId",iid,"quantity",0.1,"unit","kg"))));
   var recipe=json.readTree(mvc.perform(post("/api/v1/recipes").with(manager).contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
   mvc.perform(put("/api/v1/recipes/"+recipe.path("id").asLong()).with(manager).contentType("application/json").content(body)).andExpect(status().isOk());
   mvc.perform(get("/api/v1/recipes/"+recipe.path("id").asLong()).with(manager)).andExpect(status().isOk()).andExpect(jsonPath("$.product.sizeVolumes.S").value(350));
  }
  mvc.perform(get("/api/v1/recipes").with(manager)).andExpect(status().isOk());
  mvc.perform(delete("/api/products/"+pid).with(manager)).andExpect(status().isNoContent());assertFalse(products.findById(pid).orElseThrow().isActive());
  // Delete only a new, unreferenced ingredient; preserve recipes and historical records.
  var spare=json.readTree(mvc.perform(post("/api/inventory/ingredients").with(manager).contentType("application/json").content(ingredientBody.replace(tag,tag+"x"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
  mvc.perform(delete("/api/inventory/ingredients/"+spare.path("id").asLong()).with(manager)).andExpect(status().isNoContent());
 }
 @Test void aiLimitsRejectBeforeSavingExtraMessages() {
  assertTarget();String tag="limit"+UUID.randomUUID().toString().substring(0,8);
  Employee e=employees.save(Employee.builder().username(tag).fullName(tag).password("unused-fixture").role(Employee.Role.SERVER).active(true).build());
  Object oldKey=org.springframework.test.util.ReflectionTestUtils.getField(ai,"apiKey");
  Object oldMinute=org.springframework.test.util.ReflectionTestUtils.getField(ai,"perMinute");
  Object oldDay=org.springframework.test.util.ReflectionTestUtils.getField(ai,"perDay");
  try {
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"apiKey","");
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"perMinute",1);
   assertEquals("ERROR",ai.chat(e,"test missing config").answer().status());
   assertEquals(429,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ai.chat(e,"again")).getStatusCode().value());
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"perDay",1);
   assertEquals(429,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ai.chat(e,"daily")).getStatusCode().value());
   assertEquals(2,ai.history(tag).size());
  } finally {
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"apiKey",oldKey);
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"perMinute",oldMinute);
   org.springframework.test.util.ReflectionTestUtils.setField(ai,"perDay",oldDay);
  }
 }
}
