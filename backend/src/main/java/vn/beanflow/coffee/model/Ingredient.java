package vn.beanflow.coffee.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "ingredients")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class Ingredient {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @NotBlank @Size(max=30) @Column(nullable = false, unique = true, length = 30)
    private String code;
    @NotBlank @Size(max=255) @Column(nullable = false)
    private String name;
    @NotBlank @Size(max=30) @Column(nullable = false, length = 30)
    private String unit;
    @NotNull @PositiveOrZero @Digits(integer=9,fraction=3) @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal quantity;
    @NotNull @PositiveOrZero @Digits(integer=9,fraction=3) @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal minimumQuantity;
    private LocalDate nearestExpiryDate;
    /** Tồn tại khu pha chế (đã xuất từ kho lưu trữ). Bán hàng chỉ trừ ở đây. Cột quantity = kho lưu trữ. */
    @Builder.Default @PositiveOrZero @Digits(integer=9,fraction=3)
    @Column(name = "bar_quantity", precision = 12, scale = 3)
    private BigDecimal barQuantity = BigDecimal.ZERO;
    /** Mức tối thiểu tại khu pha chế để cảnh báo xuất thêm. */
    @Builder.Default @PositiveOrZero @Digits(integer=9,fraction=3)
    @Column(name = "bar_minimum_quantity", precision = 12, scale = 3)
    private BigDecimal barMinimumQuantity = BigDecimal.ZERO;
    /** Giá vốn cho 1 đơn vị (không bắt buộc). Dùng tính chi phí/lợi nhuận khi có dữ liệu. */
    @PositiveOrZero @Digits(integer=12,fraction=2) @Column(name = "unit_cost", precision = 14, scale = 2)
    private BigDecimal unitCost;
    /** Retired items retain balances and history but are excluded from the working catalog. */
    @Builder.Default @Column(nullable=false) private boolean active=true;
    /** Aggregate safety and explicitly confirmed package configuration. Legacy lots are archived only. */
    @Builder.Default @Column(nullable=false) private boolean stockBlocked=false;
    @Size(max=255) private String stockBlockReason;
    @Size(max=30) private String packageUnit;
    @Positive @Digits(integer=9,fraction=3) private BigDecimal unitsPerPackage;
    @Builder.Default @Column(nullable=false) private boolean packagingRequired=false;
    @Size(max=30) private String requiredRecipeUnit;
    @Builder.Default @Column(nullable=false) private boolean recipeConfigurationRequired=false;
    @Builder.Default @Column(nullable=false) private boolean materialConversionPending=false;
    @Size(max=255) private String legacyMaterialName;
    @Size(max=500) private String configurationNote;
}
