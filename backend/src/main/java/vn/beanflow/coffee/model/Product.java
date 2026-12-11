package vn.beanflow.coffee.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.*;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

@Entity
@Table(name = "products")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class Product {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @NotBlank @Column(nullable = false)
    private String name;
    @NotBlank @Column(nullable = false)
    private String category;
    @org.hibernate.annotations.Formula("(select c.kind from product_categories c where c.name = category)")
    private String categoryKind;
    @NotNull @PositiveOrZero @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;
    // Empty map keeps the original one-price product behaviour.
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "product_size_prices", joinColumns = @JoinColumn(name = "product_id"))
    @MapKeyColumn(name = "size_label", length = 16)
    @Column(name = "size_price", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private Map<String, BigDecimal> sizePrices = new LinkedHashMap<>();
    // Dung tích thành phẩm (ml) theo size. Mặc định S=350, M=500, L=700.
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "product_size_volumes", joinColumns = @JoinColumn(name = "product_id"))
    @MapKeyColumn(name = "size_label", length = 16)
    @Column(name = "volume_ml", nullable = false)
    @Builder.Default
    private Map<String, Integer> sizeVolumes = new LinkedHashMap<>();
    @Column(length = 500)
    private String description;
    @Column(name = "image_url", length = 500)
    private String imageUrl;
    @Builder.Default @Column(nullable = false)
    private boolean active = true;
}
