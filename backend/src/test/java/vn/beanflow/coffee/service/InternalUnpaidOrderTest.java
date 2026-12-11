package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import vn.beanflow.coffee.dto.ApiDtos.OrderItemRequest;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InternalUnpaidOrderTest {
    @Test void draftNeverRecordsPaymentOrDeductsInventory() {
        var orders = mock(OrderRepository.class);
        var products = mock(ProductRepository.class);
        var employees = mock(EmployeeRepository.class);
        var stock = mock(StockDeductionService.class);
        var safety = mock(DatabaseSafety.class);
        Product product = Product.builder().id(1L).name("Cake").category("Bánh ngọt").price(new BigDecimal("15000")).build();
        when(products.findById(1L)).thenReturn(Optional.of(product));
        when(employees.findByUsernameAndActiveTrue("cashier")).thenReturn(Optional.of(Employee.builder().username("cashier").build()));
        when(orders.saveAndFlush(any(CustomerOrder.class))).thenAnswer(call -> {
            CustomerOrder order = call.getArgument(0); order.setId(42L); return order;
        });
        var service = new OrderService(orders, products, employees, stock, safety);
        CustomerOrder order = service.createInternalUnpaidOrder(CustomerOrder.OrderType.DINE_IN, null,
                List.of(new OrderItemRequest(1L, 2, null, null, null, null)), "cashier", "test-key");
        assertNull(order.getPaidAt());
        assertFalse(order.getStockDeducted());
        assertEquals(new BigDecimal("30000"), order.getTotal());
        verify(stock, never()).deductForPaidOrder(any());
        verify(stock, never()).reserveForPaidOrder(any(), any());
    }
}
