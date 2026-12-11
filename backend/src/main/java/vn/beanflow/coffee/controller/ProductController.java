package vn.beanflow.coffee.controller;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.model.Product;
import vn.beanflow.coffee.repository.ProductRepository;
import vn.beanflow.coffee.service.ProductSizeRules;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.math.BigDecimal;

@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
public class ProductController {
    private final ProductRepository repository;
    private final vn.beanflow.coffee.service.ProductImageService images;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    private boolean categoryIsDrink(String category) {
        var rows=jdbc.query("select kind from product_categories where name=?", (rs,n)->rs.getString(1), category);
        if (rows.size()!=1) throw new IllegalArgumentException("Danh mục không tồn tại");
        return "DRINK".equals(rows.get(0));
    }

    @PostMapping(value = "/{id}/image", consumes = "multipart/form-data")
    public Product uploadImage(@PathVariable Long id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
        return images.upload(id, file);
    }

    @DeleteMapping("/{id}/image")
    public Product deleteImage(@PathVariable Long id) { return images.remove(id); }

    @GetMapping
    public List<Product> list(@RequestParam(defaultValue = "true") boolean activeOnly) {
        return activeOnly ? repository.findByActiveTrueOrderByCategoryAscNameAsc() : repository.findAll();
    }

    @PostMapping
    @org.springframework.transaction.annotation.Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Product create(@Valid @RequestBody Product product) {
        jdbc.execute("select pg_advisory_xact_lock(73248129)");
        product.setId(null);
        product.setImageUrl(null);
        product.setSizePrices(applySizeRules(product.getCategory(), product.getPrice(), validateSizes(product.getSizePrices())));
        product.setSizeVolumes(applyVolumeRules(product.getCategory(), validateVolumes(product.getSizeVolumes())));
        return repository.save(product);
    }

    @PutMapping("/{id}")
    @org.springframework.transaction.annotation.Transactional
    public Product update(@PathVariable Long id, @Valid @RequestBody Product input) {
        jdbc.execute("select pg_advisory_xact_lock(73248129)");
        Product product = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy món: " + id));
        product.setName(input.getName());
        product.setCategory(input.getCategory());
        product.setPrice(input.getPrice());
        Map<String, BigDecimal> sizes = input.getSizePrices() != null ? validateSizes(input.getSizePrices()) : product.getSizePrices();
        product.setSizePrices(applySizeRules(input.getCategory(), input.getPrice(), sizes));
        Map<String, Integer> volumes = input.getSizeVolumes() != null && !input.getSizeVolumes().isEmpty()
                ? validateVolumes(input.getSizeVolumes()) : product.getSizeVolumes();
        product.setSizeVolumes(applyVolumeRules(input.getCategory(), volumes));
        product.setDescription(input.getDescription());
        product.setActive(input.isActive());
        return repository.save(product);
    }

    /** Món nước luôn có đủ giá S/M/L; món bánh/đồ ăn không phân size. */
    private Map<String, BigDecimal> applySizeRules(String category, BigDecimal price, Map<String, BigDecimal> sizes) {
        if (!categoryIsDrink(category)) return new LinkedHashMap<>();
        Map<String, BigDecimal> result = ProductSizeRules.defaultSizePrices(price);
        if (sizes != null) sizes.forEach((size, value) -> { if (result.containsKey(size)) result.put(size, value); });
        return result;
    }

    /** Món nước luôn có dung tích S/M/L (mặc định 350/500/700ml); món không phân size thì không có. */
    private Map<String, Integer> applyVolumeRules(String category, Map<String, Integer> volumes) {
        if (!categoryIsDrink(category)) return new LinkedHashMap<>();
        Map<String, Integer> result = ProductSizeRules.defaultSizeVolumes();
        if (volumes != null) volumes.forEach((size, value) -> { if (result.containsKey(size)) result.put(size, value); });
        return result;
    }

    private Map<String, Integer> validateVolumes(Map<String, Integer> incoming) {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (incoming == null || incoming.isEmpty()) return result;
        for (var entry : incoming.entrySet()) {
            String size = entry.getKey() == null ? "" : entry.getKey().trim().toUpperCase(java.util.Locale.ROOT);
            if (!List.of("S", "M", "L").contains(size)) throw new IllegalArgumentException("Size chỉ được là S, M hoặc L");
            if (entry.getValue() == null || entry.getValue() <= 0 || entry.getValue() > 5000)
                throw new IllegalArgumentException("Dung tích size " + size + " phải từ 1 đến 5000 ml");
            result.put(size, entry.getValue());
        }
        return result;
    }

    private Map<String, BigDecimal> validateSizes(Map<String, BigDecimal> incoming) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        if (incoming == null || incoming.isEmpty()) return result;
        if (incoming.size() > 3) throw new IllegalArgumentException("Chỉ hỗ trợ size S, M, L");
        for (var entry : incoming.entrySet()) {
            String size = entry.getKey() == null ? "" : entry.getKey().trim().toUpperCase(java.util.Locale.ROOT);
            if (!List.of("S", "M", "L").contains(size)) throw new IllegalArgumentException("Size chỉ được là S, M hoặc L");
            if (entry.getValue() == null || entry.getValue().signum() < 0) throw new IllegalArgumentException("Giá theo size phải không âm");
            result.put(size, entry.getValue());
        }
        return result;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable Long id) {
        Product product = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy món: " + id));
        product.setActive(false);
        repository.save(product);
    }
}
