package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class InternalAcknowledgementServiceTest {
    @Test void disabledByDefaultDoesNotAccessDatabase() {
        var jdbc = mock(JdbcTemplate.class);
        var service = new InternalAcknowledgementService(jdbc, mock(TransactionTemplate.class), false, "beanflow");
        assertThrows(ResponseStatusException.class, () -> service.confirmByTokenHash("a".repeat(64)));
        verifyNoInteractions(jdbc);
    }

    @Test void rejectsAnyDatabaseOtherThanMain() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("select current_database()", String.class)).thenReturn("beanflow_demo");
        var service = new InternalAcknowledgementService(jdbc, mock(TransactionTemplate.class), true, "beanflow");
        assertThrows(ResponseStatusException.class, () -> service.confirmByTokenHash("a".repeat(64)));
        verify(jdbc).queryForObject("select current_database()", String.class);
        verifyNoMoreInteractions(jdbc);
    }
}
