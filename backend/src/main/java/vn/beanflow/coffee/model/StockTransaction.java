package vn.beanflow.coffee.model;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "stock_transactions")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class StockTransaction {
    /** IN: nhập kho lưu trữ. OUT: xuất kho lưu trữ sang khu pha chế. SALE: trừ khu pha chế khi đơn Hoàn thành (tự động). */
    public enum Type { IN, OUT, SALE }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    private Ingredient ingredient;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 10)
    private Type type;
    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal quantity;
    private LocalDate expiryDate;
    private String supplier;
    private String note;
    /** Đơn hàng gây ra giao dịch SALE (để không trừ trùng và thống kê). */
    @Column(name = "order_id")
    private Long orderId;
    /** Giá vốn đơn vị tại thời điểm bán (null nếu chưa cấu hình). */
    @Column(name = "unit_cost", precision = 14, scale = 2)
    private BigDecimal unitCost;
    @Column(length=30) private String unitSnapshot;
    @Column(precision=18,scale=6) private BigDecimal inputQuantity;
    @Column(length=30) private String inputUnit;
    @Column(nullable = false)
    private LocalDateTime createdAt;
}
