package vn.beanflow.coffee.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.Product;
import vn.beanflow.coffee.model.Recipe;
import vn.beanflow.coffee.repository.ProductRepository;
import vn.beanflow.coffee.repository.RecipeRepository;
import vn.beanflow.coffee.service.RecipeCoverageService;
import vn.beanflow.coffee.service.RecipeRules;
import java.util.Comparator;
import java.util.List;

/**
 * Hoàn thiện công thức S/M/L cho món nước khi khởi động:
 * - Size đã có công thức đang dùng: GIỮ NGUYÊN, không ghi đè.
 * - Size chưa có: chỉ khôi phục khi DB có sẵn định lượng cụ thể cho đúng size đó (bản ghi cũ của chính size này).
 * - KHÔNG nhân/chia công thức chung theo dung tích, không sao chép công thức chung sang size (tránh công thức giả).
 *   Công thức chung được giữ làm tham khảo; size còn thiếu ở trạng thái "Chưa thiết lập" để quản lý nhập.
 */
@Slf4j
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.initialize-sizes", havingValue = "true")
@Order(3)
@RequiredArgsConstructor
public class RecipeSizeInitializer implements CommandLineRunner {
    private final ProductRepository products;
    private final RecipeRepository recipes;
    private final RecipeCoverageService coverage;

    @Override
    @Transactional
    public void run(String... args) {
        for (Product product : products.findAll()) {
            if (product.getSizePrices() == null || product.getSizePrices().isEmpty()) continue;
            for (String size : product.getSizePrices().keySet()) {
                List<Recipe> all = recipes.findByProductIdAndSizeLabel(product.getId(), size);
                if (all.stream().anyMatch(Recipe::isActive)) continue;
                all.stream().filter(r -> RecipeRules.problems(r).isEmpty())
                        .max(Comparator.comparing(Recipe::getVersion))
                        .ifPresent(r -> {
                            r.setActive(true);
                            recipes.save(r);
                            log.info("Khôi phục công thức có sẵn cho {} – size {}", product.getName(), size);
                        });
            }
        }
        coverage.coverage().forEach(p -> p.sizes().stream()
                .filter(s -> s.status() != RecipeCoverageService.Status.OK)
                .forEach(s -> log.warn("Công thức {}: {}{} ({})", s.status() == RecipeCoverageService.Status.MISSING ? "chưa thiết lập" : "không hợp lệ",
                        p.name(), "DEFAULT".equals(s.size()) ? "" : " – " + s.size() + (s.volumeMl() == null ? "" : " (" + s.volumeMl() + "ml)"),
                        String.join("; ", s.problems()))));
    }
}
