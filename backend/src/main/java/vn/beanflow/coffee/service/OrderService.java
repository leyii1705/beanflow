package vn.beanflow.coffee.service;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Quy trình: giỏ hàng (nháp, chỉ ở trình duyệt) → chọn thanh toán → xác nhận thành công
 * → tạo đơn chính thức (Chờ pha chế) + giữ chỗ nguyên liệu. Nguyên liệu khu pha chế chỉ bị trừ khi đơn Hoàn thành.
 * Không có hủy/xóa đơn. Đơn cũ chưa thanh toán/đã hủy giữ nguyên, chỉ đọc.
 */
@Service
@RequiredArgsConstructor
public class OrderService {
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final EmployeeRepository employeeRepository;
    private final StockDeductionService stockDeductionService;
    private final DatabaseSafety databaseSafety;

    /** Kiểm tra giỏ hàng (giá, size, công thức, nguyên liệu khu pha chế) mà không ghi gì vào DB. */
    @Transactional(readOnly = true)
    public BigDecimal validateCart(CustomerOrder.OrderType orderType, String note, List<OrderItemRequest> items) {
        CustomerOrder draft = buildDraft(orderType, note, items);
        stockDeductionService.ensureAvailable(draft, reservedByOpenOrders());
        return draft.getTotal();
    }

    @Transactional(readOnly = true)
    public OrderResponse previewCart(CustomerOrder.OrderType type, String note, List<OrderItemRequest> items) {
        CustomerOrder draft = buildDraft(type, note, items);
        stockDeductionService.ensureAvailable(draft, reservedByOpenOrders());
        return toResponse(draft);
    }

    /** Creates an unpaid order for an internal QR acknowledgement. It is not revenue or a paid reservation. */
    @Transactional
    public CustomerOrder createInternalUnpaidOrder(CustomerOrder.OrderType type, String note,
            List<OrderItemRequest> items, String username, String idempotencyKey) {
        String key = "INTERNAL-DRAFT-" + idempotencyKey;
        if (idempotencyKey == null || idempotencyKey.isBlank() || key.length() > 80)
            throw new IllegalArgumentException("Khóa đơn hàng không hợp lệ");
        databaseSafety.lockPaymentKey("order:" + key);
        Optional<CustomerOrder> existing = orderRepository.findByIdempotencyKey(key);
        if (existing.isPresent()) return existing.get();
        CustomerOrder draft = buildDraft(type, note, items);
        stockDeductionService.ensureAvailable(draft, reservedByOpenOrders());
        draft.setIdempotencyKey(key);
        draft.setCashier(employeeRepository.findByUsernameAndActiveTrue(username)
                .orElseThrow(() -> new IllegalStateException("Tài khoản thu ngân không hợp lệ")));
        draft.setStatus(CustomerOrder.Status.PENDING);
        draft.setPaymentMethod(CustomerOrder.PaymentMethod.QR);
        draft.setPaidAt(null);
        draft.setStockDeducted(false);
        CustomerOrder saved = orderRepository.saveAndFlush(draft);
        saved.setCode("BF-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMdd")) + "-" + String.format("%04d", saved.getId()));
        return orderRepository.saveAndFlush(saved);
    }

    /** Thanh toán tiền mặt tại quầy. Gửi lại cùng idempotencyKey sẽ trả về đúng đơn đã tạo, không xử lý lần hai. */
    @Transactional
    public OrderResponse checkoutCash(CheckoutRequest request, String username) {
        if (request.paymentMethod() != CustomerOrder.PaymentMethod.CASH)
            throw new IllegalArgumentException("Thanh toán QR phải đi qua cổng thanh toán QR");
        return toResponse(createPaidOrder(request.orderType(), request.note(), request.items(),
                CustomerOrder.PaymentMethod.CASH, username, "CASH-" + request.idempotencyKey().trim(), null));
    }

    /**
     * Tạo đơn chính thức đã thanh toán. Phải gọi trong giao dịch; mọi lỗi (thiếu nguyên liệu...) sẽ rollback toàn bộ:
     * không có đơn, không trừ kho, không có doanh thu.
     */
    @Transactional
    public CustomerOrder createPaidOrder(CustomerOrder.OrderType orderType, String note, List<OrderItemRequest> items,
                                        CustomerOrder.PaymentMethod method, String username, String idempotencyKey,
                                        BigDecimal expectedTotal) {
        databaseSafety.lockPaymentKey("order:" + idempotencyKey);
        Optional<CustomerOrder> existing = orderRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) return existing.get();
        CustomerOrder order = buildDraft(orderType, note, items);
        if (expectedTotal != null && order.getTotal().compareTo(expectedTotal) != 0)
            throw new IllegalStateException("Giá món đã thay đổi sau khi tạo giao dịch. Vui lòng tạo lại thanh toán.");
        LocalDateTime now = LocalDateTime.now();
        order.setIdempotencyKey(idempotencyKey);
        order.setCashier(employeeRepository.findByUsernameAndActiveTrue(username)
                .orElseThrow(() -> new IllegalStateException("Tài khoản thu ngân không hợp lệ")));
        order.setPaymentMethod(method);
        order.setPaidAt(now);
        order.setStatus(CustomerOrder.Status.PENDING);
        order.setStockDeducted(false);
        CustomerOrder saved = orderRepository.saveAndFlush(order);
        saved.setCode("BF-" + now.format(DateTimeFormatter.ofPattern("yyMMdd")) + "-" + String.format("%04d", saved.getId()));
        // Thanh toán KHÔNG trừ nguyên liệu; chỉ kiểm tra còn đủ sau khi giữ chỗ cho đơn đang chờ.
        stockDeductionService.reserveForPaidOrder(saved, () -> reservedExcluding(saved.getId()));
        return orderRepository.saveAndFlush(saved);
    }

    @Transactional(readOnly = true)
    public Optional<OrderResponse> findByIdempotencyKey(String key) {
        return orderRepository.findByIdempotencyKey(key).map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> findAll() {
        return orderRepository.findAllByOrderByCreatedAtDesc().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse findOne(Long id) {
        return toResponse(orderRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy đơn hàng: " + id)));
    }

    /** Invoked only on the first valid internal QR confirmation, inside the same transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void consumeForInternalConfirmation(Long id) {
        CustomerOrder order = orderRepository.lockById(id).orElseThrow();
        if (order.getPaidAt() != null || order.getStatus() != CustomerOrder.Status.PENDING || !Boolean.FALSE.equals(order.getStockDeducted()))
            throw new IllegalStateException("Đơn QR không hợp lệ để trừ kho");
        // Xác nhận đã nhận tiền KHÔNG trừ kho: chỉ giữ chỗ + chụp giá vốn; kho chỉ trừ khi Hoàn thành.
        stockDeductionService.reserveForPaidOrder(order, () -> reservedExcluding(id));
        orderRepository.saveAndFlush(order);
    }

    /** Chỉ cho phép: Chờ pha chế → Đang pha chế → Hoàn thành. Không hủy. */
    @Transactional
    public OrderResponse updateStatus(Long id, CustomerOrder.Status status) {
        CustomerOrder order = orderRepository.lockById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy đơn hàng: " + id));
        if (status == CustomerOrder.Status.CANCELLED)
            throw new IllegalStateException("Hệ thống không hỗ trợ hủy đơn hàng.");
        if ((order.getPaidAt() == null && !databaseSafety.hasInternalConfirmation(order.getId())) || order.getStatus() == CustomerOrder.Status.CANCELLED)
            throw new IllegalStateException("Đơn cũ chưa thanh toán hoặc đã hủy được giữ nguyên, không thể cập nhật.");
        CustomerOrder.Status next = switch (order.getStatus()) {
            case PENDING -> CustomerOrder.Status.PREPARING;
            case PREPARING -> CustomerOrder.Status.COMPLETED;
            default -> null;
        };
        if (order.getStatus() == status && status == CustomerOrder.Status.COMPLETED) return toResponse(order);
        if (next == null) throw new IllegalStateException("Đơn đã hoàn thành.");
        if (status != next)
            throw new IllegalStateException("Chỉ được chuyển theo thứ tự Chờ pha chế → Đang pha chế → Hoàn thành.");
        if(next==CustomerOrder.Status.COMPLETED && order.getStockDeducted()==null)
            throw new IllegalStateException("Đơn cũ chưa xác minh đã trừ nguyên liệu hay chưa; cần đối soát lịch sử trước khi hoàn thành, không tự trừ lại");
        // Trừ nguyên liệu khu pha chế đúng 1 lần khi Hoàn thành. Chỉ áp dụng đơn mới (stock_deducted = false);
        // đơn cũ đã trừ lúc thanh toán (true) hoặc dữ liệu cũ (null) không bị trừ lại.
        if (next == CustomerOrder.Status.COMPLETED && Boolean.FALSE.equals(order.getStockDeducted()))
            stockDeductionService.deductForPaidOrder(order);
        order.setStatus(next);
        return toResponse(orderRepository.save(order));
    }

    /** Nguyên liệu đã giữ chỗ cho đơn đã thanh toán nhưng chưa hoàn thành. */
    public java.util.Map<Long, BigDecimal> reservedByOpenOrders() {
        return reservedExcluding(null);
    }

    private java.util.Map<Long, BigDecimal> reservedExcluding(Long orderId) {
        List<CustomerOrder> open = orderRepository.findOpenUndeducted();
        if (open == null) return java.util.Map.of();
        List<CustomerOrder> all = new java.util.ArrayList<>(open);
        // Đơn QR đã xác nhận nhận tiền (paid_at vẫn null) cũng giữ chỗ nguyên liệu cho tới khi Hoàn thành.
        for (Long qrId : databaseSafety.openInternalConfirmedOrderIds()) {
            if (all.stream().noneMatch(o -> o.getId().equals(qrId))) orderRepository.findById(qrId).ifPresent(all::add);
        }
        return stockDeductionService.requiredForOrders(all.stream().filter(o -> !o.getId().equals(orderId)).toList());
    }

    private CustomerOrder buildDraft(CustomerOrder.OrderType orderType, String note, List<OrderItemRequest> items) {
        if (items == null || items.isEmpty()) throw new IllegalArgumentException("Giỏ hàng trống");
        CustomerOrder order = CustomerOrder.builder()
                .status(CustomerOrder.Status.PENDING)
                .orderType(orderType)
                .note(note)
                .total(BigDecimal.ZERO)
                .createdAt(LocalDateTime.now())
                .build();
        BigDecimal total = BigDecimal.ZERO;
        for (OrderItemRequest line : items) {
            if (line.quantity() <= 0) throw new IllegalArgumentException("Số lượng món phải dương");
            Product product = productRepository.findById(line.productId())
                    .filter(Product::isActive)
                    .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy món đang bán: " + line.productId()));
            String size = line.sizeLabel() == null ? null : line.sizeLabel().trim().toUpperCase(Locale.ROOT);
            if (size != null && size.isBlank()) size = null;
            BigDecimal unitPrice;
            Integer volume = null;
            if (product.getSizePrices() == null || product.getSizePrices().isEmpty()) {
                if (size != null && !"DEFAULT".equals(size)) throw new IllegalArgumentException("Món không phân size: " + product.getName());
                size = null;
                unitPrice = product.getPrice();
            } else {
                if (size == null || !product.getSizePrices().containsKey(size))
                    throw new IllegalArgumentException("Hãy chọn size hợp lệ cho món: " + product.getName());
                unitPrice = product.getSizePrices().get(size);
                volume = product.getSizeVolumes() == null ? null : product.getSizeVolumes().get(size);
            }
            total = total.add(unitPrice.multiply(BigDecimal.valueOf(line.quantity())));
            order.addItem(OrderItem.builder()
                    .product(product)
                    .productNameSnapshot(product.getName())
                    .quantity(line.quantity())
                    .unitPrice(unitPrice)
                    .sizeLabel(size)
                    .volumeMl(volume)
                    .note(line.note())
                    .build());
        }
        order.setTotal(total);
        return order;
    }

    public OrderResponse toResponse(CustomerOrder order) {
        List<OrderLineResponse> items = order.getItems().stream()
                .map(item -> new OrderLineResponse(
                        item.getProduct().getId(),
                        item.displayName(),
                        item.getQuantity(),
                        item.getUnitPrice(),
                        item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())),
                        item.getNote(),
                        item.getSizeLabel(),
                        item.getVolumeMl(),
                        item.displayLabel()))
                .toList();
        return new OrderResponse(order.getId(), order.getCode(), order.getStatus(), order.getOrderType(),
                order.getPaymentMethod(), order.getTableName(), order.getNote(), order.getTotal(),
                order.getCreatedAt(), order.getPaidAt(), order.getPaidAt() != null,
                order.getCashier() == null ? null : order.getCashier().getFullName(), items,
                order.getPaidAt() == null && databaseSafety.hasInternalConfirmation(order.getId()),
                databaseSafety.qrPaymentStatus(order.getId()),
                databaseSafety.internalConfirmedAt(order.getId()));
    }
}
