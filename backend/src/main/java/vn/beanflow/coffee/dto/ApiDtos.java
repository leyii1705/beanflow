package vn.beanflow.coffee.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.model.StockTransaction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class ApiDtos {
    private ApiDtos() {}

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record LoginResponse(Long id, String fullName, String username, Employee.Role role) {}

    public record OrderItemRequest(
            @NotNull Long productId,
            @NotNull @Min(1) Integer quantity,
            String note,
            String sizeLabel,
            Integer volumeMl,
            String displayLabel) {}

    /** Giỏ hàng tại quầy (chưa phải đơn chính thức). */
    public record CartRequest(
            @NotNull CustomerOrder.OrderType orderType,
            String note,
            @NotEmpty @Size(max = 50) List<@Valid OrderItemRequest> items) {}

    /** Xác nhận thanh toán tiền mặt: chỉ khi thành công mới tạo đơn chính thức (Chờ pha chế). */
    public record CheckoutRequest(
            @NotNull CustomerOrder.OrderType orderType,
            String note,
            @NotEmpty @Size(max = 50) List<@Valid OrderItemRequest> items,
            @NotNull CustomerOrder.PaymentMethod paymentMethod,
            @NotBlank @Size(max = 60) String idempotencyKey) {}

    public record OrderLineResponse(
            Long productId,
            String productName,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String note,
            String sizeLabel,
            Integer volumeMl,
            String displayLabel) {}

    public record OrderResponse(
            Long id,
            String code,
            CustomerOrder.Status status,
            CustomerOrder.OrderType orderType,
            CustomerOrder.PaymentMethod paymentMethod,
            String tableName,
            String note,
            BigDecimal total,
            LocalDateTime createdAt,
            LocalDateTime paidAt,
            boolean paid,
            String cashierName,
            List<OrderLineResponse> items,
            boolean internalConfirmed,
            String qrPaymentStatus,
            LocalDateTime internalConfirmedAt) {}

    public record StockRequest(
            @NotNull @Positive Long ingredientId,
            @NotNull StockTransaction.Type type,
            @NotNull @DecimalMin("0.001") @Digits(integer=9, fraction=3) BigDecimal quantity,
            LocalDate expiryDate,
            @Size(max=255) String supplier,
            @Size(max=255) String note,
            @Size(max=30) String unit) {
        public StockRequest(Long ingredientId,StockTransaction.Type type,BigDecimal quantity,LocalDate expiryDate,String supplier,String note) {
            this(ingredientId,type,quantity,expiryDate,supplier,note,null);
        }
    }

    public record DashboardResponse(
            BigDecimal todayRevenue,
            long todayOrderCount,
            BigDecimal averageOrderValue,
            long lowStockCount,
            long internalQrOrderCount,
            BigDecimal internalQrAmount,
            long recordedOrderCount,
            BigDecimal recordedAmount,
            BigDecimal cost, BigDecimal profit, boolean costComplete, String costNote,
            vn.beanflow.coffee.service.StatsService.CostCoverage costCoverage,
            BigDecimal testAmount, BigDecimal realRevenue) {}
}
