package vn.beanflow.coffee.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

/** Internal acknowledgement only; it must never call createPaidOrder or mutate revenue. */
@Service
public class InternalAcknowledgementService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final boolean enabled;
    private final String database;

    public InternalAcknowledgementService(JdbcTemplate jdbc, TransactionTemplate transactions,
            @Value("${app.internal-acknowledgement.enabled:false}") boolean enabled,
            @Value("${app.internal-acknowledgement.database:beanflow}") String database) {
        this.database = database;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.enabled = enabled;
    }

    /** Accepts a token hash calculated by trusted server code, never a client-supplied order total. */
    public String confirmByTokenHash(String tokenHash) {
        requireAvailable();
        if (tokenHash == null || !tokenHash.matches("[0-9a-f]{64}"))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return transactions.execute(status -> {
            var matches = jdbc.queryForList("select * from internal_qr_confirmations where token_hash=? for update", tokenHash);
            if (matches.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            Map<String,Object> confirmation = matches.get(0);
            String current = (String) confirmation.get("status");
            if ("CONFIRMED_INTERNAL".equals(current)) return current;
            if (!"PENDING".equals(current)) throw new ResponseStatusException(HttpStatus.CONFLICT);
            if (!((Timestamp)confirmation.get("expires_at")).toLocalDateTime().isAfter(LocalDateTime.now())) {
                jdbc.update("update internal_qr_confirmations set status='EXPIRED' where id=?", confirmation.get("id"));
                return "EXPIRED";
            }
            var order = jdbc.queryForMap("select total, paid_at, status from customer_orders where id=? for update", confirmation.get("order_id"));
            if (order.get("paid_at") != null || "CANCELLED".equals(order.get("status"))
                    || ((BigDecimal)order.get("total")).compareTo((BigDecimal)confirmation.get("amount")) != 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng không còn hợp lệ");
            jdbc.update("update internal_qr_confirmations set status='CONFIRMED_INTERNAL',confirmed_at=? where id=?",
                    LocalDateTime.now(), confirmation.get("id"));
            return "CONFIRMED_INTERNAL";
        });
    }

    public void requireAvailable() {
        if (!enabled || !database.equals(jdbc.queryForObject("select current_database()", String.class)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
