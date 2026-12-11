package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.service.*;
import java.math.*;
import java.security.Principal;
import java.time.LocalDate;
import java.util.*;

@RestController @RequestMapping("/api/inventory/ingredients/{id}/configuration")
@PreAuthorize("hasRole('MANAGER')") @RequiredArgsConstructor
public class IngredientConfigurationController {
 private final IngredientRepository ingredients;private final DatabaseSafety safety;private final JdbcTemplate jdbc;
 public record Amount(@NotNull Long recipeItemId,@NotNull @DecimalMin("0.001") @Digits(integer=11,fraction=3) BigDecimal quantity) {}
 public record Configure(@NotBlank @Size(max=30) String unit,@Size(max=30) String packageUnit,
  @Positive @Digits(integer=9,fraction=3) BigDecimal unitsPerPackage,@NotBlank String expectedUnit,
  @NotNull BigDecimal expectedStorage,BigDecimal expectedBar,@NotBlank @Size(max=200) String note,@AssertTrue boolean confirmed,
  boolean materialChangeConfirmed,@PositiveOrZero @Digits(integer=9,fraction=3) BigDecimal actualStorage,
  @PositiveOrZero @Digits(integer=9,fraction=3) BigDecimal actualBar,LocalDate expiryDate,List<@Valid Amount> recipes,
  @PositiveOrZero @Digits(integer=9,fraction=3) BigDecimal actualMinimum,@PositiveOrZero @Digits(integer=9,fraction=3) BigDecimal actualBarMinimum) {}
 private boolean same(BigDecimal a,BigDecimal b){return a==null?b==null:b!=null&&a.compareTo(b)==0;}
 @GetMapping public Map<String,Object> get(@PathVariable Long id){
  Ingredient i=ingredients.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  return Map.of("ingredient",i,"recipes",jdbc.queryForList("select ri.id recipe_item_id,r.id recipe_id,p.name product_name,r.size_label,ri.quantity,ri.unit from recipe_items ri join recipes r on r.id=ri.recipe_id join products p on p.id=r.product_id where ri.ingredient_id=? and r.active order by p.id,r.size_label",id));
 }
 private BigDecimal scaled(BigDecimal value){try{BigDecimal exact=value.setScale(3,RoundingMode.UNNECESSARY);if(exact.compareTo(new BigDecimal("999999999.999"))>0)throw new IllegalArgumentException("Giá trị quy đổi vượt giới hạn kho");return exact;}catch(ArithmeticException ex){throw new IllegalArgumentException("Không làm tròn số tồn khi đổi đơn vị",ex);}}
 @PutMapping @Transactional public Ingredient configure(@PathVariable Long id,@Valid @RequestBody Configure req,Principal actor){
  Ingredient i=ingredients.lockById(id).orElseThrow();safety.refreshLockedIngredient(i);
  if(!i.getUnit().equals(req.expectedUnit())||!same(i.getQuantity(),req.expectedStorage())||!same(i.getBarQuantity(),req.expectedBar()))
   throw new ResponseStatusException(HttpStatus.CONFLICT,"Số tồn/đơn vị đã đổi; tải lại trước khi xác nhận");
  var before=jdbc.queryForMap("select to_jsonb(i)::text value from ingredients i where id=?",id).get("value");
  var lines=jdbc.queryForList("select ri.id,ri.quantity,ri.unit from recipe_items ri join recipes r on r.id=ri.recipe_id where ri.ingredient_id=? and r.active order by ri.id for update of ri",id);
  String old=i.getUnit(),next=req.unit().trim();
  String pack=req.packageUnit()==null||req.packageUnit().isBlank()?i.getPackageUnit():req.packageUnit().trim();
  BigDecimal factor=req.unitsPerPackage()==null?i.getUnitsPerPackage():req.unitsPerPackage();
  if(factor!=null&&(pack==null||UnitConverter.normalize(pack).equals(UnitConverter.normalize(next))))throw new IllegalArgumentException("Đơn vị đóng gói cần khác đơn vị quản lý và phải rõ ràng");
  if(i.getUnitsPerPackage()!=null && (!same(i.getUnitsPerPackage(),factor)||!Objects.equals(i.getPackageUnit(),pack)) && jdbc.queryForObject("select count(*) from stock_transactions where ingredient_id=?",Long.class,id)>0)
   throw new IllegalArgumentException("Quy cách đã có lịch sử không được đổi trực tiếp; cần nguyên liệu/quy cách riêng để bảo toàn truy vết");
  if(i.isPackagingRequired()&&(factor==null||pack==null||UnitConverter.normalize(pack).equals(UnitConverter.normalize(next))))
   throw new IllegalArgumentException("Cần quy cách đóng gói đã xác nhận và đơn vị quản lý miếng");
  if(i.getRequiredRecipeUnit()!=null && !UnitConverter.compatible(next,i.getRequiredRecipeUnit()))
   throw new IllegalArgumentException("Đơn vị mới cần tương thích "+i.getRequiredRecipeUnit());
  BigDecimal multiplier=BigDecimal.ONE;
  if(i.isMaterialConversionPending()){
   if(jdbc.queryForObject("select count(*) from inventory_order_reservations s join customer_orders o on o.id=s.order_id where ingredient_id=? and o.stock_deducted=false and o.status in('PENDING','PREPARING')",Long.class,id)>0)
    throw new IllegalStateException("Còn đơn đang giữ chỗ; chưa thể xác nhận chuyển đổi vật chất");
   if(!req.materialChangeConfirmed()||req.actualStorage()==null||req.actualBar()==null||req.actualMinimum()==null||req.expiryDate()==null||req.expiryDate().isBefore(StatsService.today()))
    throw new IllegalArgumentException("Chuyển đường rắn thành syrup cần xác nhận vật chất, tồn thực tế hai khu vực và hạn syrup thực tế; không tự đổi kg sang ml");
   i.setQuantity(req.actualStorage());i.setBarQuantity(req.actualBar());i.setNearestExpiryDate(req.expiryDate());
   i.setMinimumQuantity(req.actualMinimum());i.setBarMinimumQuantity(req.actualBarMinimum());i.setUnitCost(null);
  }else if(!UnitConverter.normalize(old).equals(UnitConverter.normalize(next))){
   if(UnitConverter.compatible(old,next))multiplier=UnitConverter.convert(BigDecimal.ONE,old,next);
   else if(factor!=null&&UnitConverter.normalize(old).equals(UnitConverter.normalize(pack)))multiplier=factor;
   else throw new IllegalArgumentException("Không có quy tắc đổi "+old+" sang "+next+" được xác nhận");
   i.setQuantity(scaled(i.getQuantity().multiply(multiplier)));
   if(i.getBarQuantity()!=null)i.setBarQuantity(scaled(i.getBarQuantity().multiply(multiplier)));
   i.setMinimumQuantity(scaled(i.getMinimumQuantity().multiply(multiplier)));
   if(i.getBarMinimumQuantity()!=null)i.setBarMinimumQuantity(scaled(i.getBarMinimumQuantity().multiply(multiplier)));
   if(i.getUnitCost()!=null){try{i.setUnitCost(i.getUnitCost().divide(multiplier,2,RoundingMode.UNNECESSARY));}catch(ArithmeticException ex){throw new IllegalArgumentException("Giá vốn đơn vị mới không biểu diễn chính xác; không tự làm tròn",ex);}}
   var reservations=jdbc.queryForList("select order_id,quantity from inventory_order_reservations s join customer_orders o on o.id=s.order_id where ingredient_id=? and o.stock_deducted=false and o.status in('PENDING','PREPARING')",id);
   for(var row:reservations)jdbc.update("update inventory_order_reservations set quantity=? where order_id=? and ingredient_id=?",scaled(((BigDecimal)row.get("quantity")).multiply(multiplier)),row.get("order_id"),id);
  }
  // Historical movements retain their original quantity and explicit original unit.
  jdbc.update("update stock_transactions set unit_snapshot=? where ingredient_id=? and unit_snapshot is null",old,id);
  jdbc.update("update recipe_items set unit=? where ingredient_id=? and (unit is null or trim(unit)='')",old,id);
  if(i.isRecipeConfigurationRequired()){
   Map<Long,BigDecimal> amounts=new HashMap<>();
   if(req.recipes()!=null)for(Amount amount:req.recipes()){if(amounts.put(amount.recipeItemId(),amount.quantity())!=null)throw new IllegalArgumentException("Trùng dòng công thức");}
   if(amounts.size()!=lines.size()||lines.stream().anyMatch(line->!amounts.containsKey(((Number)line.get("id")).longValue())))
    throw new IllegalArgumentException("Phải nhập định lượng "+i.getRequiredRecipeUnit()+" được xác nhận cho TẤT CẢ công thức/size liên quan");
   for(var line:lines){BigDecimal q=amounts.get(((Number)line.get("id")).longValue());UnitConverter.convert(q,i.getRequiredRecipeUnit(),next);jdbc.update("update recipe_items set quantity=?,unit=? where id=?",q,i.getRequiredRecipeUnit(),line.get("id"));}
  }
  if(i.getQuantity().compareTo(new BigDecimal("999999999.999"))>0||i.getBarQuantity()!=null&&i.getBarQuantity().compareTo(new BigDecimal("999999999.999"))>0)throw new IllegalArgumentException("Số tồn mới vượt độ chính xác kho");
  i.setUnit(next);i.setPackageUnit(pack);i.setUnitsPerPackage(factor);i.setRecipeConfigurationRequired(false);i.setMaterialConversionPending(false);i.setConfigurationNote("Đã xác nhận: "+req.note());
  ingredients.saveAndFlush(i);
  jdbc.update("insert into audit_logs(action,actor,created_at,detail,entity_id,entity_type,outcome) values ('RECONCILE',?,localtimestamp,?,?,'INGREDIENT_CONFIGURATION','SUCCESS')",actor.getName(),"before="+before+"; recipesBefore="+lines+"; after="+i.getQuantity()+"/"+i.getBarQuantity()+" "+next+"; note="+req.note(),id.toString());
  return i;
 }
}
