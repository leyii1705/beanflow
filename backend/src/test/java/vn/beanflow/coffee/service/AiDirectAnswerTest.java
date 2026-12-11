package vn.beanflow.coffee.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.AiChatMessageRepository;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiDirectAnswerTest {
    @Test void lowBarStockIsAnsweredWithoutGemini() {
        var stats = mock(StatsService.class);
        when(stats.stock()).thenReturn(List.of(new StatsService.StockItem(1L, "A", "Sữa", "lít", BigDecimal.TEN,
                BigDecimal.ONE, new BigDecimal("0.2"), BigDecimal.ONE, false, true, "Xuất thêm")));
        var service = new AiAssistantService(stats, mock(AiChatMessageRepository.class), new ObjectMapper());
        assertTrue(service.directAnswer("Nguyên liệu khu pha chế sắp hết?", new StatsService.Viewer(Employee.Role.MANAGER)).contains("Sữa"));
        verify(stats).stock();
    }
}
