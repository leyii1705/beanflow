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

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_syrup_final_test_20261116","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false","spring.jpa.hibernate.ddl-auto=validate"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="BEANFLOW_SYRUP_TESTS",matches="true")
class SyrupProposalIntegrationTest {
 @Autowired IngredientRepository ingredients;@Autowired RecipeRepository recipes;@Autowired ProductRepository products;
 @Autowired InventoryService inventory;@Autowired OrderService orders;@Autowired StatsService stats;
 @Autowired JdbcTemplate jdbc;@Autowired PlatformTransactionManager tm;@Autowired org.springframework.test.web.servlet.MockMvc mvc;
 static BigDecimal n(String s){return new BigDecimal(s);}void eq(BigDecimal a,BigDecimal b){assertEquals(0,a.compareTo(b));}
 void rollback(Runnable run){new TransactionTemplate(tm).executeWithoutResult(tx->{try{assertEquals("beanflow_syrup_final_test_20261116",jdbc.queryForObject("select current_database()",String.class));run.run();}finally{tx.setRollbackOnly();}});}
 BigDecimal revenue(){return stats.summary(StatsService.Period.DAY,StatsService.today(),new StatsService.Viewer(Employee.Role.MANAGER)).current().revenue();}
 @TestFactory Stream<DynamicTest> allThirtyRecipesAreValid(){return recipes.findByActiveTrue().stream().map(r->DynamicTest.dynamicTest("VALID "+r.getProduct().getName()+" "+r.getSizeLabel(),()->rollback(()->{
  Recipe actual=recipes.findById(r.getId()).orElseThrow();assertTrue(RecipeRules.problems(actual).isEmpty(),()->RecipeRules.problems(actual).toString());
  for(RecipeItem i:actual.getItems()){assertNotNull(i.getQuantity());assertTrue(i.getQuantity().signum()>0);assertTrue(i.getIngredient().isActive());assertNotEquals("DUONG",i.getIngredient().getCode());}
  if(actual.getItems().stream().anyMatch(i->i.getIngredient().getCode().equals("SYRUP-DUONG")))assertTrue(actual.getProposalNote().contains("ĐỀ XUẤT"));
 })));}
 @TestFactory Stream<DynamicTest> everySizedProposalPaymentCompletionAndPdf(){return recipes.findByActiveTrue().stream().filter(r->!r.getSizeLabel().equals("DEFAULT")&&r.getProposalNote()!=null).map(r->DynamicTest.dynamicTest("SALE "+r.getProduct().getName()+" "+r.getSizeLabel(),()->rollback(()->{
  String tag="ST"+UUID.randomUUID().toString().substring(0,8);Recipe source=recipes.findById(r.getId()).orElseThrow();
  for(String code:List.of("SUP-CUP-S","SUP-CUP-M","SUP-CUP-L","SUP-STRAW","SUP-SPOON","SUP-BAG")){Ingredient i=ingredients.findByCode(code).orElseThrow();inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("100"),null,null,"TEST ONLY"));inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("100"),null,null,"TEST ONLY"));}
  Ingredient syrup=ingredients.findByCode("SYRUP-DUONG").orElseThrow();inventory.transact(new StockRequest(syrup.getId(),StockTransaction.Type.IN,n("1000"),null,null,"TEST ONLY"));inventory.transact(new StockRequest(syrup.getId(),StockTransaction.Type.OUT,n("1000"),null,null,"TEST ONLY"));
  Product p=products.saveAndFlush(Product.builder().name("TEST ONLY "+source.getProduct().getName()+tag).category(source.getProduct().getCategory()).price(n("10000")).sizePrices(new LinkedHashMap<>(Map.of(source.getSizeLabel(),n("10000")))).build());
  Recipe copy=new Recipe();copy.setProduct(p);copy.setSizeLabel(source.getSizeLabel());copy.setActive(true);Map<Long,BigDecimal> expected=new LinkedHashMap<>();
  int k=0;for(RecipeItem raw:source.getItems()){
   Ingredient i=raw.getIngredient();if(!i.getCode().equals("SYRUP-DUONG")){
    i=ingredients.saveAndFlush(Ingredient.builder().code(tag+(k++)).name("TEST ONLY "+i.getName()).unit(i.getUnit()).quantity(n("0")).barQuantity(n("0")).minimumQuantity(n("0")).packageUnit(i.getPackageUnit()).unitsPerPackage(i.getUnitsPerPackage()).build());
    inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("100"),null,null,"TEST ONLY"));inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("100"),null,null,"TEST ONLY"));
   }
   RecipeItem l=new RecipeItem();l.setRecipe(copy);l.setIngredient(i);l.setQuantity(raw.getQuantity());l.setUnit(raw.getUnit());copy.getItems().add(l);expected.put(i.getId(),RecipeRules.perServing(l).multiply(n("2")));
  }recipes.saveAndFlush(copy);
  Product cake=products.saveAndFlush(Product.builder().name("TEST ONLY cake"+tag).category("Bánh ngọt").price(n("5000")).build());
  var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,"TEST ONLY",List.of(new OrderItemRequest(p.getId(),2,null,source.getSizeLabel(),null,null),new OrderItemRequest(cake.getId(),2,null,null,null,null)),CustomerOrder.PaymentMethod.CASH,tag);
  BigDecimal before=revenue();var o=orders.checkoutCash(request,"manager");assertEquals(o.id(),orders.checkoutCash(request,"manager").id());eq(before.add(o.total()),revenue());eq(n("1000"),syrup.getBarQuantity());
  orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);ingredients.flush();
  for(var e:expected.entrySet()){BigDecimal start=e.getKey().equals(syrup.getId())?n("1000"):n("100");eq(start.subtract(e.getValue()),jdbc.queryForObject("select bar_quantity from ingredients where id=?",BigDecimal.class,e.getKey()));}
  eq(n("98"),ingredients.findByCode("SUP-CUP-"+source.getSizeLabel()).orElseThrow().getBarQuantity());eq(n("98"),ingredients.findByCode("SUP-STRAW").orElseThrow().getBarQuantity());eq(n("98"),ingredients.findByCode("SUP-SPOON").orElseThrow().getBarQuantity());eq(n("99"),ingredients.findByCode("SUP-BAG").orElseThrow().getBarQuantity());
  long history=jdbc.queryForObject("select count(*) from stock_transactions where order_id=?",Long.class,o.id());orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);assertEquals(history,jdbc.queryForObject("select count(*) from stock_transactions where order_id=?",Long.class,o.id()));eq(before.add(o.total()),revenue());
  try{mvc.perform(get("/api/v1/invoices/"+o.id()+"/pdf").with(user("manager").roles("MANAGER"))).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/pdf"));}catch(Exception e){throw new RuntimeException(e);}
  System.out.println("SYRUP TEST "+source.getProduct().getName()+" "+source.getSizeLabel()+" qty2: 1000 -> "+syrup.getBarQuantity()+" ml; all raw materials/cup/straw/spoon/bag verified in PostgreSQL; rollback");
 })));}
 @Test void emptyRealInventoryBlocksPaymentWithoutInventingStock(){rollback(()->{
  Ingredient syrup=ingredients.findByCode("SYRUP-DUONG").orElseThrow();eq(n("0"),syrup.getQuantity());eq(n("0"),syrup.getBarQuantity());
  Recipe r=recipes.findByActiveTrue().stream().filter(x->x.getProposalNote()!=null&&x.getSizeLabel().equals("S")).findFirst().orElseThrow();
  BigDecimal before=revenue();assertThrows(RuntimeException.class,()->orders.validateCart(CustomerOrder.OrderType.TAKEAWAY,null,List.of(new OrderItemRequest(r.getProduct().getId(),1,null,"S",null,null))));eq(n("0"),syrup.getBarQuantity());eq(before,revenue());
  assertThrows(IllegalStateException.class,()->inventory.transact(new StockRequest(syrup.getId(),StockTransaction.Type.OUT,n("1"),null,null,"TEST ONLY insufficient")));
 });}
}
