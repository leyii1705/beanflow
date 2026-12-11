package vn.beanflow.coffee.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.beanflow.coffee.dto.ApiDtos.CartRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.Map;
import java.sql.Timestamp;
import java.math.BigDecimal;
import vn.beanflow.coffee.dto.ApiDtos.OrderResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Separate from the demo payment service: acknowledgement never makes an order paid. */
@Service
public class MainInternalQrService {
    private final InternalAcknowledgementService acknowledgement;
    private final OrderService orders;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final InvoicePdfService invoices;
    private final SecureRandom random = new SecureRandom();

    public record Created(String token, String transactionCode, Long orderId, String orderCode) {}
    public record View(String transactionCode, String status, BigDecimal amount, LocalDateTime expiresAt,
                       OrderResponse order, Long orderId) {}

    public MainInternalQrService(InternalAcknowledgementService acknowledgement, OrderService orders,
                                 JdbcTemplate jdbc, TransactionTemplate transactions, InvoicePdfService invoices) {
        this.acknowledgement = acknowledgement; this.orders = orders; this.jdbc = jdbc; this.transactions = transactions; this.invoices = invoices;
    }

    public Created create(CartRequest cart, String key, String username) {
        acknowledgement.requireAvailable();
        if (key == null || key.isBlank() || key.length() > 60) throw new IllegalArgumentException("Khóa giao dịch không hợp lệ");
        return transactions.execute(status -> {
            // Retrying with the same key (e.g. staff closed the QR window) reopens the same order.
            var existing = jdbc.queryForList("select c.transaction_code, c.order_id, o.code from internal_qr_confirmations c join customer_orders o on o.id=c.order_id where c.idempotency_key=? and c.status='PENDING'", key);
            if (!existing.isEmpty()) {
                var e = existing.get(0);
                return new Created("", (String) e.get("transaction_code"), ((Number) e.get("order_id")).longValue(), (String) e.get("code"));
            }
            var order = orders.createInternalUnpaidOrder(cart.orderType(), cart.note(), cart.items(), username, key);
            byte[] secret = new byte[32]; random.nextBytes(secret);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
            String code = "IQR-" + UUID.randomUUID();
            LocalDateTime now = LocalDateTime.now();
            jdbc.update("insert into internal_qr_confirmations(transaction_code,token_hash,idempotency_key,order_id,amount,status,created_by,created_at,expires_at) values (?,?,?,?,?,'PENDING',?,?,?)",
                    code, hash(token), key, order.getId(), order.getTotal(), username, now, now.plusMinutes(30));
            return new Created(token, code, order.getId(), order.getCode());
        });
    }

    public void requireAvailable() { acknowledgement.requireAvailable(); }

    public View view(String token) {
        requireAvailable();
        Map<String,Object> row = row(token, false);
        if ("CONFIRMED_INTERNAL".equals(row.get("status")) && row.get("pdf_bytes") == null) ensurePdf(row);
        return toView(row);
    }

    public View confirm(String token) {
        requireAvailable();
        String result = transactions.execute(status -> {
            Map<String,Object> before = row(token, true);
            String previous = (String) before.get("status");
            String current = acknowledgement.confirmByTokenHash(hash(token));
            if ("PENDING".equals(previous) && "CONFIRMED_INTERNAL".equals(current))
                orders.consumeForInternalConfirmation(((Number)before.get("order_id")).longValue());
            return current;
        });
        if ("CONFIRMED_INTERNAL".equals(result)) ensurePdf(row(token, false));
        return view(token);
    }

    public View cancel(String token) {
        requireAvailable();
        return transactions.execute(status -> {
            Map<String,Object> row = row(token, true);
            if ("CONFIRMED_INTERNAL".equals(row.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT);
            if ("PENDING".equals(row.get("status"))) {
                String next = "CANCELLED";
                jdbc.update("update internal_qr_confirmations set status=? where id=?", next, row.get("id"));
                row.put("status", next);
            }
            return toView(row);
        });
    }

    /** Staff actions addressed by order id (the latest QR attempt of the order). */
    public View viewByOrder(Long orderId) {
        requireAvailable();
        Map<String,Object> row = rowByOrder(orderId, false);
        if ("CONFIRMED_INTERNAL".equals(row.get("status")) && row.get("pdf_bytes") == null) ensurePdf(row);
        return toView(row);
    }

    public View confirmByOrder(Long orderId) {
        requireAvailable();
        String result = transactions.execute(status -> {
            Map<String,Object> before = rowByOrder(orderId, true);
            String previous = (String) before.get("status");
            String current = acknowledgement.confirmByTokenHash((String) before.get("token_hash"));
            if ("PENDING".equals(previous) && "CONFIRMED_INTERNAL".equals(current))
                orders.consumeForInternalConfirmation(orderId);
            return current;
        });
        if ("CONFIRMED_INTERNAL".equals(result)) ensurePdf(rowByOrder(orderId, false));
        return toView(rowByOrder(orderId, false));
    }

    public View cancelByOrder(Long orderId) {
        requireAvailable();
        return transactions.execute(status -> {
            Map<String,Object> row = rowByOrder(orderId, true);
            if ("CONFIRMED_INTERNAL".equals(row.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT, "Giao dịch đã xác nhận nhận tiền, không thể hủy");
            if ("PENDING".equals(row.get("status"))) {
                String next = "CANCELLED";
                jdbc.update("update internal_qr_confirmations set status=? where id=?", next, row.get("id"));
                row.put("status", next);
            }
            return toView(row);
        });
    }

    public byte[] receipt(Long orderId) {
        requireAvailable();
        var rows = jdbc.queryForList("select * from internal_qr_confirmations where order_id=? and status='CONFIRMED_INTERNAL' order by id desc limit 1", orderId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        Map<String,Object> row = rows.get(0);
        if (row.get("pdf_bytes") == null) ensurePdf(row);
        byte[] pdf = jdbc.queryForObject("select pdf_bytes from internal_qr_confirmations where id=?", byte[].class, row.get("id"));
        if (pdf == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Chưa tạo được chứng từ, vui lòng thử lại");
        return pdf;
    }

    private void ensurePdf(Map<String,Object> row) {
        if (!"CONFIRMED_INTERNAL".equals(row.get("status")) || row.get("pdf_bytes") != null) return;
        try {
            byte[] bytes = invoices.generateInternal(((Number)row.get("order_id")).longValue(), ((Timestamp)row.get("confirmed_at")).toLocalDateTime());
            jdbc.update("update internal_qr_confirmations set pdf_bytes=?,pdf_error=null where id=? and pdf_bytes is null", bytes, row.get("id"));
        } catch (Exception e) {
            jdbc.update("update internal_qr_confirmations set pdf_error=? where id=? and pdf_bytes is null", e.getClass().getSimpleName(), row.get("id"));
        }
    }

    private Map<String,Object> rowByOrder(Long orderId, boolean lock) {
        var rows = jdbc.queryForList("select * from internal_qr_confirmations where order_id=? order by id desc limit 1" + (lock ? " for update" : ""), orderId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    private Map<String,Object> row(String token, boolean lock) {
        var rows = jdbc.queryForList("select * from internal_qr_confirmations where token_hash=?" + (lock ? " for update" : ""), hash(token));
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    private View toView(Map<String,Object> row) {
        LocalDateTime expires = ((Timestamp)row.get("expires_at")).toLocalDateTime();
        String state = (String)row.get("status");
        if ("PENDING".equals(state) && !expires.isAfter(LocalDateTime.now())) state = "EXPIRED";
        long id = ((Number)row.get("order_id")).longValue();
        return new View((String)row.get("transaction_code"), state, (BigDecimal)row.get("amount"), expires, orders.findOne(id), id);
    }

    private static String hash(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}"))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
