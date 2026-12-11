package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.service.OrderService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Không có API tạo đơn chưa thanh toán, hủy hoặc xóa đơn. */
@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {
    private final OrderService service;

    @GetMapping
    public List<OrderResponse> list() {
        return service.findAll();
    }

    @GetMapping("/{id}")
    public OrderResponse one(@PathVariable Long id) {
        return service.findOne(id);
    }

    /** Kiểm tra giỏ hàng trước khi thu tiền (không tạo đơn, không trừ kho). */
    @PostMapping("/validate")
    public Map<String, BigDecimal> validate(@Valid @RequestBody CartRequest request) {
        return Map.of("total", service.validateCart(request.orderType(), request.note(), request.items()));
    }

    /** Xác nhận đã thu tiền mặt → tạo đơn chính thức (Chờ pha chế), chưa trừ nguyên liệu (trừ khi Hoàn thành). Idempotent theo idempotencyKey. */
    @PostMapping("/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse checkout(@Valid @RequestBody CheckoutRequest request, Authentication auth) {
        try {
            return service.checkoutCash(request, auth.getName());
        } catch (DataIntegrityViolationException duplicate) {
            // Hai yêu cầu đồng thời cùng khóa: yêu cầu sau nhận lại đơn của yêu cầu trước.
            return service.findByIdempotencyKey("CASH-" + request.idempotencyKey().trim()).orElseThrow(() -> duplicate);
        }
    }

    @PatchMapping("/{id}/status")
    public OrderResponse updateStatus(@PathVariable Long id, @RequestParam CustomerOrder.Status status) {
        return service.updateStatus(id, status);
    }
}
