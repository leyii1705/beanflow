package vn.beanflow.coffee.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.Product;
import vn.beanflow.coffee.model.Recipe;
import vn.beanflow.coffee.repository.ProductRepository;
import vn.beanflow.coffee.repository.RecipeRepository;
import java.math.BigDecimal;
import java.util.*;

/** Tình trạng công thức của từng món + size: Đã thiết lập / Chưa thiết lập / Không hợp lệ. */
@Service
@RequiredArgsConstructor
public class RecipeCoverageService {
    public enum Status { OK, MISSING, INVALID }
    public record SizeCoverage(String size, Integer volumeMl, BigDecimal price, Status status, Long recipeId, List<String> problems) {}
    public record ProductCoverage(Long productId, String name, String category, boolean sized,
                                  List<SizeCoverage> sizes, Long referenceRecipeId) {}

    private static final List<String> ORDER = List.of("S", "M", "L");
    private final ProductRepository products;
    private final RecipeRepository recipes;

    @Transactional(readOnly = true)
    public List<ProductCoverage> coverage() {
        Map<String, Recipe> active = new HashMap<>();
        for (Recipe r : recipes.findByActiveTrue()) active.putIfAbsent(r.getProduct().getId() + "|" + r.getSizeLabel(), r);
        List<ProductCoverage> result = new ArrayList<>();
        for (Product p : products.findByActiveTrueOrderByCategoryAscNameAsc()) {
            boolean sized = p.getSizePrices() != null && !p.getSizePrices().isEmpty();
            List<String> sizes = sized ? ORDER.stream().filter(p.getSizePrices()::containsKey).toList() : List.of("DEFAULT");
            List<SizeCoverage> list = new ArrayList<>();
            for (String size : sizes) {
                Recipe r = active.get(p.getId() + "|" + size);
                List<String> problems = r == null ? List.of() : RecipeRules.problems(r);
                Status status = r == null ? (SupplyRules.isCake(p) ? Status.OK : Status.MISSING) : problems.isEmpty() ? Status.OK : Status.INVALID;
                list.add(new SizeCoverage(size, sized ? p.getSizeVolumes().get(size) : null,
                        sized ? p.getSizePrices().get(size) : p.getPrice(), status, r == null ? null : r.getId(), problems));
            }
            // Công thức chung của món nước: chỉ là dữ liệu tham khảo, không dùng để trừ kho.
            Recipe reference = sized ? active.get(p.getId() + "|DEFAULT") : null;
            result.add(new ProductCoverage(p.getId(), p.getName(), p.getCategory(), sized, list, reference == null ? null : reference.getId()));
        }
        return result;
    }
}
