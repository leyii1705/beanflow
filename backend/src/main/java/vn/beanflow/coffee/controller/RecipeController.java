package vn.beanflow.coffee.controller;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import vn.beanflow.coffee.service.RecipeCoverageService;
import vn.beanflow.coffee.service.RecipeRules;
import vn.beanflow.coffee.service.UnitConverter;
import java.math.*;import java.util.*;

/**
 * Công thức pha chế theo món + size: mỗi cặp món/size có đúng MỘT công thức.
 * Lưu = cập nhật trực tiếp công thức hiện tại (không tạo phiên bản, không lưu lịch sử).
 * Bản ghi phiên bản cũ trong DB (nếu có) được giữ nguyên để không mất dữ liệu nhưng không còn hiển thị/sử dụng.
 * Đơn vị đo nhập tự do nếu quy đổi được sang đơn vị kho (g↔kg, ml↔lít) hoặc trùng đơn vị kho.
 */
@RestController @RequestMapping("/api/v1/recipes") @RequiredArgsConstructor
public class RecipeController {
 private final RecipeRepository recipes;private final ProductRepository products;private final IngredientRepository ingredients;private final RecipeCoverageService coverage;
 public record Line(@NotNull Long ingredientId,@NotNull @DecimalMin("0.001") @Digits(integer=11,fraction=3) BigDecimal quantity,String unit){}
 public record RecipeInput(@NotNull Long productId,String sizeLabel,@NotEmpty List<@Valid Line> items){}

 /** Chỉ trả về công thức đang dùng của từng món + size. */
 @GetMapping @Transactional(readOnly=true) public List<Recipe> list(){return recipes.findByActiveTrue().stream().map(this::ready).toList();}
 /** Món nào / size nào đã có, chưa có hoặc có công thức không hợp lệ. */
 @GetMapping("/coverage") public List<RecipeCoverageService.ProductCoverage> coverage(){return coverage.coverage();}

 @GetMapping("/{id}") @Transactional(readOnly=true) public Recipe one(@PathVariable Long id){return get(id);}

 /** Tạo mới hoặc ghi đè công thức của món + size. */
 @PostMapping @Transactional @PreAuthorize("hasRole('MANAGER')")
 public Recipe save(@Valid @RequestBody RecipeInput in){
  Product product=products.findById(in.productId()).orElseThrow(()->new EntityNotFoundException("Không tìm thấy món"));
  String size=normalizeSize(product,in.sizeLabel());
  List<Recipe> existing=recipes.findByProductIdAndSizeLabel(product.getId(),size);
  Recipe r=existing.stream().filter(Recipe::isActive).findFirst().orElse(null);
  if(r==null){
   r=new Recipe();r.setProduct(product);r.setSizeLabel(size);
   // Giữ ràng buộc duy nhất cũ (product, size, version) khi DB còn bản ghi cũ.
   r.setVersion(existing.stream().mapToInt(Recipe::getVersion).max().orElse(0)+1);
   r.setActive(true);
  }
  fill(r,product,in.items());
  return recipes.save(r);
 }

 @PutMapping("/{id}") @Transactional @PreAuthorize("hasRole('MANAGER')")
 public Recipe update(@PathVariable Long id,@Valid @RequestBody RecipeInput in){
  Recipe r=get(id);
  if(!r.isActive())throw new IllegalStateException("Công thức này không còn được sử dụng");
  if(!r.getProduct().getId().equals(in.productId()))throw new IllegalArgumentException("Không được đổi món của công thức");
  fill(r,r.getProduct(),in.items());
  return recipes.save(r);
 }

 private Recipe get(Long id){return ready(recipes.findById(id).orElseThrow(()->new EntityNotFoundException("Không tìm thấy công thức")));}

 /** Materialize response collections while the controller transaction is still open. */
 private Recipe ready(Recipe r){
  r.getProduct().getSizePrices().size();
  r.getProduct().getSizeVolumes().size();
  r.getItems().forEach(line->line.getIngredient().getName());
  return r;
 }

 /** Món có giá size: chỉ nhận S/M/L đã cấu hình. Món không phân size: DEFAULT. */
 private String normalizeSize(Product product,String raw){
  String size=raw==null||raw.isBlank()?"DEFAULT":raw.trim().toUpperCase(Locale.ROOT);
  Map<String,BigDecimal> sizes=product.getSizePrices();
  if(sizes!=null&&!sizes.isEmpty()){
   if(!sizes.containsKey(size))throw new IllegalArgumentException("Món "+product.getName()+" bán theo size "+String.join("/",sizes.keySet())+"; hãy chọn một size hợp lệ");
  }else if(!"DEFAULT".equals(size))throw new IllegalArgumentException("Món "+product.getName()+" không phân size; dùng công thức chung");
  return size;
 }

 /** Thêm/sửa/xóa dòng nguyên liệu; đơn vị đo có thể khác đơn vị kho nếu quy đổi được (g↔kg, ml↔lít). */
 private void fill(Recipe r,Product product,List<Line> lines){
  Set<Long> ids=new HashSet<>();r.getItems().clear();
  for(Line l:lines){
   if(!ids.add(l.ingredientId()))throw new IllegalArgumentException("Nguyên liệu bị trùng trong công thức");
   if(l.quantity()==null||l.quantity().signum()<=0)throw new IllegalArgumentException("Định lượng phải lớn hơn 0");
   Ingredient ingredient=ingredients.findById(l.ingredientId()).orElseThrow(()->new EntityNotFoundException("Không tìm thấy nguyên liệu"));
   if (!ingredient.isActive()) throw new IllegalArgumentException(ingredient.getName()+": nguyên liệu đã ngừng sử dụng");
   String unit=l.unit()==null||l.unit().isBlank()?ingredient.getUnit():l.unit().trim();
   if(unit.length()>30)throw new IllegalArgumentException("Đơn vị đo quá dài");
   if(ingredient.getRequiredRecipeUnit()!=null && !UnitConverter.normalize(unit).equals(UnitConverter.normalize(ingredient.getRequiredRecipeUnit())))
    throw new IllegalArgumentException(ingredient.getName()+": công thức mới phải dùng "+ingredient.getRequiredRecipeUnit()+", cấu hình đơn vị nguyên liệu trước");
   if(!UnitConverter.compatible(unit,ingredient.getUnit(),ingredient))
    throw new IllegalArgumentException(ingredient.getName()+": đơn vị \""+unit+"\" không quy đổi được sang đơn vị kho \""+ingredient.getUnit()+"\"");
   RecipeItem item=new RecipeItem();item.setRecipe(r);item.setIngredient(ingredient);
   item.setQuantity(l.quantity().setScale(3,RoundingMode.UNNECESSARY));
   item.setUnit(unit);
   if(item.getQuantity().signum()<=0||UnitConverter.convert(item.getQuantity(),unit,ingredient.getUnit(),ingredient).signum()<=0)
    throw new IllegalArgumentException(ingredient.getName()+": định lượng quá nhỏ (tối thiểu tương đương 0,001 "+ingredient.getUnit()+")");
   r.getItems().add(item);
  }
  List<String> problems=RecipeRules.problems(r);
  if(!problems.isEmpty())throw new IllegalArgumentException("Công thức chưa hợp lệ: "+String.join("; ",problems));
 }
}
