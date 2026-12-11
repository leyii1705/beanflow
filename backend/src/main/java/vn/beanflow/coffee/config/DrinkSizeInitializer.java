package vn.beanflow.coffee.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.Product;
import vn.beanflow.coffee.repository.ProductRepository;
import vn.beanflow.coffee.service.ProductSizeRules;

/**
 * Bổ sung giá size và dung tích S/M/L cho các món nước chưa có giá size, để trang Bán hàng
 * luôn yêu cầu chọn size với món nước. Chỉ thêm khi món chưa có giá size;
 * không ghi đè giá size quản lý đã nhập và không sửa đơn hàng cũ.
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.initialize-sizes", havingValue = "true")
@Order(2)
@RequiredArgsConstructor
public class DrinkSizeInitializer implements CommandLineRunner {
    private final ProductRepository productRepository;

    @Override
    @Transactional
    public void run(String... args) {
        for (Product product : productRepository.findAll()) {
            if (product.getCategoryKind() != null ? !"DRINK".equals(product.getCategoryKind()) : !ProductSizeRules.isDrink(product.getCategory())) continue;
            boolean changed = false;
            if (product.getSizePrices() == null || product.getSizePrices().isEmpty()) {
                product.setSizePrices(ProductSizeRules.defaultSizePrices(product.getPrice()));
                changed = true;
            }
            // Bổ sung dung tích mặc định (S=350, M=500, L=700ml) cho size chưa có; không ghi đè giá trị quản lý đã sửa.
            var volumes = new java.util.LinkedHashMap<String, Integer>(product.getSizeVolumes() == null ? java.util.Map.of() : product.getSizeVolumes());
            for (var entry : ProductSizeRules.defaultSizeVolumes().entrySet()) {
                if (product.getSizePrices().containsKey(entry.getKey()) && !volumes.containsKey(entry.getKey())) {
                    volumes.put(entry.getKey(), entry.getValue());
                    changed = true;
                }
            }
            if (!changed) continue;
            product.setSizeVolumes(volumes);
            productRepository.save(product);
        }
    }
}
