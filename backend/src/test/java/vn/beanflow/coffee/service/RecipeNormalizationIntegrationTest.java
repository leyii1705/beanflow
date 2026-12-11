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
import vn.beanflow.coffee.controller.RecipeController;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_reg_recipes_run_b",
 "spring.jpa.hibernate.ddl-auto=validate","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@AutoConfigureMockMvc
@org.springframework.security.test.context.support.WithMockUser(username="manager", roles={"MANAGER"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_RECIPE_TESTS",matches="true")
class RecipeNormalizationIntegrationTest {
 @Autowired IngredientRepository ingredients; @Autowired RecipeRepository recipes; @Autowired ProductRepository products;
 @Autowired InventoryService inventory; @Autowired OrderService orders; @Autowired RecipeController controller;
 @Autowired StatsService stats; @Autowired vn.beanflow.coffee.controller.BarAreaController barArea;
 @Autowired JdbcTemplate jdbc; @Autowired PlatformTransactionManager tm; @Autowired jakarta.persistence.EntityManager em;
 @Autowired org.springframework.test.web.servlet.MockMvc mvc;
 static BigDecimal n(String x){return new BigDecimal(x);} static void eq(String x,BigDecimal actual){assertEquals(0,n(x).compareTo(actual));}
 void rollback(Runnable run){new TransactionTemplate(tm).executeWithoutResult(tx->{try{assertEquals("beanflow_reg_recipes_run_b",jdbc.queryForObject("select current_database()",String.class));run.run();}finally{tx.setRollbackOnly();}});}
 @TestFactory Stream<DynamicTest> everyActiveRecipe(){return recipes.findByActiveTrue().stream().map(r->DynamicTest.dynamicTest(r.getProduct().getName()+" "+r.getSizeLabel(),()->rollback(()->{
  Recipe actual=recipes.findById(r.getId()).orElseThrow();List<String> problems=RecipeRules.problems(actual);
  boolean pending=actual.getItems().stream().anyMatch(i->i.getIngredient().getCode().equals("SYRUP-DUONG")&&i.getQuantity()==null);
  assertEquals(pending,!problems.isEmpty(),problems.toString());
  if(pending)assertTrue(problems.stream().anyMatch(p->p.contains("chưa xác nhận định lượng ml")&&p.contains(actual.getSizeLabel())));
  for(RecipeItem line:actual.getItems()){
   assertTrue(line.getIngredient().isActive());assertNotEquals("DUONG",line.getIngredient().getCode());
   if(line.getQuantity()!=null)assertTrue(RecipeRules.perServing(line).signum()>0);
  }
 })));}
 @TestFactory Stream<DynamicTest> milkSpecification(){return List.of("SUA-DAC","SUA-TUOI").stream().map(code->DynamicTest.dynamicTest(code,()->rollback(()->{
  Ingredient milk=ingredients.findByCode(code).orElseThrow();assertEquals("lít",milk.getUnit());assertEquals("hộp",milk.getPackageUnit());eq("1",milk.getUnitsPerPackage());
  eq("0.030",UnitConverter.convert(n("30"),"ml",milk.getUnit(),milk));
  eq("1",UnitConverter.convert(n("1"),"hộp",milk.getUnit(),milk));eq("1000",UnitConverter.convert(n("1"),milk.getUnit(),"ml",milk));
  for(Recipe r:recipes.findByActiveTrue())for(RecipeItem line:r.getItems())if(line.getIngredient().getId().equals(milk.getId())){
   assertEquals("ml",line.getUnit());
   var original=jdbc.queryForMap("select original_row->>'quantity' quantity,original_row->>'unit' unit from recipe_normalization_archive where entity_type='recipe_item' and entity_id=?",line.getId());
   eq(new BigDecimal(original.get("quantity").toString()).multiply(n("1000")).toPlainString(),line.getQuantity());
  }
  assertNotNull(milk.getQuantity()); assertTrue(milk.getQuantity().signum()>=0);
  if(milk.getBarQuantity()!=null) assertTrue(milk.getBarQuantity().signum()>=0);
 })));}
 @Test void retiredSugarIsHiddenAndCannotBeAddedToRecipes(){rollback(()->{
  Ingredient sugar=ingredients.findByCode("DUONG").orElseThrow();assertFalse(sugar.isActive());eq("25",sugar.getQuantity());assertEquals("kg",sugar.getUnit());
  assertFalse(stats.stock().stream().anyMatch(i->i.code().equals("DUONG")));
  assertFalse(barArea.get().ingredients().stream().anyMatch(i->i.code().equals("DUONG")));
  assertFalse(ingredients.findByActiveTrueOrderByIdAsc().stream().anyMatch(i->i.getId().equals(sugar.getId())));
  Recipe r=recipes.findByActiveTrue().get(0);
  assertThrows(IllegalArgumentException.class,()->controller.update(r.getId(),new RecipeController.RecipeInput(r.getProduct().getId(),r.getSizeLabel(),List.of(new RecipeController.Line(sugar.getId(),n("1"),"kg")))));
 });}
 @Test void apiHidesSugarFromWarehouseAndDropdowns()throws Exception{
  mvc.perform(get("/api/inventory").with(user("manager").roles("MANAGER"))).andExpect(status().isOk())
   .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[?(@.code == 'DUONG')]").isEmpty())
   .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[?(@.code == 'SYRUP-DUONG')].unit").value(org.hamcrest.Matchers.contains("ml")));
 }
 @Test void peachRulesAndNonMilkNonSugarLinesRemainUnchanged(){rollback(()->{
  assertEquals(30,recipes.findByActiveTrue().size());
  assertEquals(0,jdbc.queryForObject("select count(*) from (select product_id,size_label from recipes where active group by product_id,size_label having count(*)>1)x",Integer.class));
  for(Recipe r:recipes.findByActiveTrue())for(RecipeItem line:r.getItems())if(line.getIngredient().getCode().equals("DAO")&&Set.of("S","M","L").contains(r.getSizeLabel())){
   eq(Map.of("S","1","M","2","L","3").get(r.getSizeLabel()),line.getQuantity());assertEquals("miếng",line.getUnit());
  }
 });}
 @Test void savedMilkRecipeAndMaterialsDeductExactlyInPostgres(){rollback(()->{
  Map<String,BigDecimal> supplyBefore=new HashMap<>();
  for(String code:List.of("SUP-CUP-S","SUP-CUP-M","SUP-CUP-L","SUP-STRAW","SUP-SPOON","SUP-BAG")){
   Ingredient i=ingredients.findByCode(code).orElseThrow();supplyBefore.put(code,i.getBarQuantity()==null?BigDecimal.ZERO:i.getBarQuantity());inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.IN,n("20"),null,null,"TEST ONLY"));inventory.transact(new StockRequest(i.getId(),StockTransaction.Type.OUT,n("20"),null,null,"TEST ONLY"));
  }
  Ingredient milk=ingredients.findByCode("SUA-DAC").orElseThrow();BigDecimal start=milk.getBarQuantity();
  Product p=products.saveAndFlush(Product.builder().name("TEST ONLY milk "+UUID.randomUUID()).category("Cà phê").price(n("10000")).sizePrices(new LinkedHashMap<>(Map.of("S",n("10000")))).build());
  Recipe saved=controller.save(new RecipeController.RecipeInput(p.getId(),"S",List.of(new RecipeController.Line(milk.getId(),n("30"),"ml"))));recipes.flush();Long rid=saved.getId();em.clear();
  Recipe loaded=recipes.findById(rid).orElseThrow();eq("30",loaded.getItems().get(0).getQuantity());assertTrue(RecipeRules.problems(loaded).isEmpty());
  milk=ingredients.findByCode("SUA-DAC").orElseThrow();var request=new CheckoutRequest(CustomerOrder.OrderType.TAKEAWAY,"TEST ONLY",List.of(new OrderItemRequest(p.getId(),2,null,"S",null,null)),CustomerOrder.PaymentMethod.CASH,UUID.randomUUID().toString());
  var o=orders.checkoutCash(request,"manager");eq(start.toPlainString(),milk.getBarQuantity());orders.updateStatus(o.id(),CustomerOrder.Status.PREPARING);orders.updateStatus(o.id(),CustomerOrder.Status.COMPLETED);ingredients.flush();
  assertEquals(0,start.subtract(n("0.060")).compareTo(jdbc.queryForObject("select bar_quantity from ingredients where id=?",BigDecimal.class,milk.getId())));
  for(var e:Map.of("SUP-CUP-S",18,"SUP-STRAW",18,"SUP-BAG",19,"SUP-SPOON",18).entrySet())
   assertEquals(0,supplyBefore.get(e.getKey()).add(BigDecimal.valueOf(e.getValue())).compareTo(jdbc.queryForObject("select bar_quantity from ingredients where code=?",BigDecimal.class,e.getKey())), e.getKey());
 });}
}
