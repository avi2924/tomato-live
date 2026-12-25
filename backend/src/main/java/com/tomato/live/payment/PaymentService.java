package com.tomato.live.payment;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class PaymentService {
    private final JdbcTemplate db;
    PaymentService(JdbcTemplate db) { this.db = db; }

    @Transactional
    public void confirm(String event, UUID order, BigDecimal amount) {
        // Serialize payment with cancellation, restaurant acceptance and competing events.
        var rows = db.queryForList("SELECT status,payment_status,total FROM orders WHERE id=? FOR UPDATE",order);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Unknown order");
        var row = rows.getFirst();
        if (!"PLACED".equals(row.get("status")) || !"PENDING".equals(row.get("payment_status")))
            throw new ResponseStatusException(CONFLICT,"Order is not awaiting payment");
        if (amount.compareTo((BigDecimal)row.get("total")) != 0)
            throw new ResponseStatusException(BAD_REQUEST,"Payment amount mismatch");
        int inserted = db.update("""
            INSERT INTO payment_events(event_id,order_id,amount) VALUES (?,?,?)
            ON CONFLICT DO NOTHING
            """,event,order,amount);
        if (inserted != 1) throw new ResponseStatusException(CONFLICT,"Payment already processed");
        db.update("UPDATE orders SET payment_status='PAID' WHERE id=?",order);
    }
}
