package vn.beanflow.coffee.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;

@Entity
@Table(name = "order_items")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class OrderItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @JsonIgnore @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private CustomerOrder order;
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    private Product product;
    @Column(nullable = false)
    private Integer quantity;
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;
    @Column(name = "size_label", length = 16)
    private String sizeLabel;
    /** Dung tích (ml) của size tại thời điểm bán; null với món không phân size/đơn cũ. */
    @Column(name = "volume_ml")
    private Integer volumeMl;
    /** Tên món tại thời điểm bán (đơn cũ: null → dùng tên hiện tại). */
    @Column(name = "product_name_snapshot")
    private String productNameSnapshot;
    @Column(length = 300)
    private String note;

    public String displayName() {
        return productNameSnapshot != null && !productNameSnapshot.isBlank() ? productNameSnapshot : product.getName();
    }

    /** Ví dụ: "Cà phê sữa – M (500ml)". */
    public String displayLabel() {
        if (sizeLabel == null || sizeLabel.isBlank()) return displayName();
        return displayName() + " – " + sizeLabel + (volumeMl != null ? " (" + volumeMl + "ml)" : "");
    }
}
