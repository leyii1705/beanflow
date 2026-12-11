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
import vn.beanflow.coffee.service.DatabaseSafety;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.*;

@RestController
@RequestMapping("/api/inventory/reconciliation")
@PreAuthorize("hasRole('MANAGER')")
@RequiredArgsConstructor
public class InventoryReconciliationController {
 private final IngredientRepository ingredients;
 private final DatabaseSafety safety;
 private final JdbcTemplate jdbc;
 public record Count(@NotNull @PositiveOrZero @Digits(integer=9,fraction=3) BigDecimal barQuantity,
  @NotNull @PositiveOrZero @Digits(integer=9,fraction=3) BigDecimal barMinimumQuantity, BigDecimal expectedBarQuantity,
  BigDecimal expectedBarMinimumQuantity,@AssertTrue boolean confirmed,@Size(max=200) String note) {}
 public record Cost(@PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal value,BigDecimal expectedValue,
  @AssertTrue boolean confirmed,@Size(max=200) String note) {}
 private boolean same(BigDecimal a,BigDecimal b){return a==null?b==null:b!=null&&a.compareTo(b)==0;}
 private void expect(BigDecimal current,BigDecimal expected){if(!same(current,expected))throw new ResponseStatusException(HttpStatus.CONFLICT,"Dữ liệu đã thay đổi, hãy tải lại trước khi xác nhận");}
 private void audit(String type,Long id,String before,String after,String note,Principal user){
  jdbc.update("insert into audit_logs(action,actor,created_at,detail,entity_id,entity_type,outcome) values (?,?,localtimestamp,?,?,?,?)",
   "RECONCILE",user.getName(),"before="+before+"; after="+after+"; note="+note,id.toString(),type,"SUCCESS");
 }
 @PutMapping("/ingredients/{id}/count") @Transactional
 public Ingredient count(@PathVariable Long id,@Valid @RequestBody Count input,Principal user){
  Ingredient i=ingredients.lockById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  safety.refreshLockedIngredient(i);
  expect(i.getBarQuantity(),input.expectedBarQuantity());expect(i.getBarMinimumQuantity(),input.expectedBarMinimumQuantity());
  String before=i.getBarQuantity()+"/"+i.getBarMinimumQuantity();
  i.setBarQuantity(input.barQuantity());i.setBarMinimumQuantity(input.barMinimumQuantity());
  audit("BAR_COUNT",id,before,i.getBarQuantity()+"/"+i.getBarMinimumQuantity(),input.note(),user);
  return ingredients.save(i);
 }
 @PutMapping("/ingredients/{id}/cost") @Transactional
 public Ingredient ingredientCost(@PathVariable Long id,@Valid @RequestBody Cost input,Principal user){
  Ingredient i=ingredients.lockById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
  safety.refreshLockedIngredient(i);expect(i.getUnitCost(),input.expectedValue());
  audit("INGREDIENT_COST",id,String.valueOf(i.getUnitCost()),String.valueOf(input.value()),input.note(),user);
  i.setUnitCost(input.value());return ingredients.save(i);
 }
 @RequestMapping(value={"/batches","/batches/{id}/position","/batches/{id}/cost"})
 public void retiredBatchApi(){throw new ResponseStatusException(HttpStatus.GONE,"Quản lý lô đã ngừng sử dụng; dữ liệu cũ được lưu trữ, hãy dùng tổng tồn nguyên liệu");}
}