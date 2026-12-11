package vn.beanflow.coffee.controller;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.access.AccessDeniedException;
import vn.beanflow.coffee.dto.ApiDtos.StockRequest;
import vn.beanflow.coffee.model.StockTransaction;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.StockTransactionRepository;
import vn.beanflow.coffee.service.InventoryService;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StaffInventoryPermissionTest {
    @Test void staffMayTransferButMayNotReceiveOrManufactureSaleTransactions() {
        var service = mock(InventoryService.class);
        var controller = new InventoryController(mock(IngredientRepository.class), mock(StockTransactionRepository.class), service, mock(JdbcTemplate.class));
        for (String role : List.of("CASHIER", "BARISTA", "SERVER")) {
            var auth = new UsernamePasswordAuthenticationToken("staff", "", List.of(new SimpleGrantedAuthority("ROLE_" + role)));
            var out = new StockRequest(1L, StockTransaction.Type.OUT, BigDecimal.ONE, null, null, null);
            controller.transact(out, auth);
            assertThrows(AccessDeniedException.class, () -> controller.transact(new StockRequest(1L, StockTransaction.Type.IN, BigDecimal.ONE, null, null, null), auth));
            assertThrows(AccessDeniedException.class, () -> controller.transact(new StockRequest(1L, StockTransaction.Type.SALE, BigDecimal.ONE, null, null, null), auth));
        }
        verify(service, times(3)).transact(any());
    }
}
