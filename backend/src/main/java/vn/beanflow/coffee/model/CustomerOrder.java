package vn.beanflow.coffee.model;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "customer_orders")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class CustomerOrder {
    /**
     * PENDING = Chờ pha chế (đơn đã thanh toán). CANCELLED chỉ còn để đọc dữ liệu đơn cũ;
     * hệ thống không còn chức năng hủy đơn.
     */
    public enum Status { PENDING, PREPARING, COMPLETED, CANCELLED }
    public enum OrderType { DINE_IN, TAKEAWAY }
    /** VNPAY_SIMULATED: legacy value kept only so that orders already stored in the database can still be read,
     *  completed and reported. Nothing creates it any more. */
    public enum PaymentMethod { CASH, QR, VNPAY_SIMULATED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(unique = true, length = 30)
    private String code;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private Status status;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private OrderType orderType;
    @Enumerated(EnumType.STRING) @Column(length = 20)
    private PaymentMethod paymentMethod;
    private String tableName;
    private String note;
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total;
    @Column(nullable = false)
    private LocalDateTime createdAt;
    private LocalDateTime paidAt;
    /** true khi nguyên liệu đã được tự động trừ theo công thức lúc thanh toán. */
    /** Khóa chống thanh toán trùng (mỗi lần xác nhận thanh toán chỉ tạo 1 đơn). */
    @Column(name = "idempotency_key", unique = true, length = 80)
    private String idempotencyKey;
    @Column(name = "stock_deducted")
    private Boolean stockDeducted;
    @ManyToOne(fetch = FetchType.LAZY)
    private Employee cashier;
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<OrderItem> items = new ArrayList<>();

    public void addItem(OrderItem item) {
        items.add(item);
        item.setOrder(this);
    }
}
