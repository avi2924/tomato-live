package com.tomato.live.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/orders")
@SecurityRequirement(name="bearer")
public class OrderController {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    OrderController(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    record Point(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                 @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {}
    record Item(@NotBlank @Size(max=150) String name, @Min(1) @Max(1000) int quantity,
                @NotNull @Positive @Digits(integer=8,fraction=2) BigDecimal price) {}
    record Create(@NotNull UUID restaurant_id, @Valid Point delivery,
                  @Positive @Digits(integer=12,fraction=2) BigDecimal total,
                  @Size(max=100) List<@NotNull @Valid Item> items) {
        BigDecimal amount() {
            if (items == null || items.isEmpty()) {
                if (total == null) throw new ResponseStatusException(BAD_REQUEST,"Supply items or total");
                return total;
            }
            var sum = items.stream().map(i -> i.price.multiply(BigDecimal.valueOf(i.quantity)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (sum.precision() - sum.scale() > 12 || (total != null && sum.compareTo(total) != 0))
                throw new ResponseStatusException(BAD_REQUEST,"Invalid order total");
            return sum;
        }
    }
    record Change(@NotNull State status) {}

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String,Object>> create(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Create input) {
        if (!"CUSTOMER".equals(jwt.getClaimAsString("role"))) throw new ResponseStatusException(FORBIDDEN,"Customers only");
        if (key.isBlank() || key.length() > 128) throw new ResponseStatusException(BAD_REQUEST,"Invalid Idempotency-Key");
        UUID customer = UUID.fromString(jwt.getSubject());
        String body = json.valueToTree(input).toString();
        BigDecimal amount = input.amount();
        var ids = db.queryForList("""
            INSERT INTO orders(customer_id,restaurant_id,idempotency_key,request_body,total)
            SELECT ?,id,?,?::jsonb,? FROM actors WHERE id=? AND role='RESTAURANT'
            ON CONFLICT(customer_id,idempotency_key) DO NOTHING RETURNING id
            """, UUID.class, customer, key, body, amount, input.restaurant_id);
        if (!ids.isEmpty()) {
            history(ids.getFirst(),customer,State.PLACED);
            return ResponseEntity.status(CREATED).body(read(ids.getFirst(),jwt));
        }
        // A new READ COMMITTED statement sees the winning insert after a concurrent conflict.
        var prior = db.queryForList("""
            SELECT id,request_body=?::jsonb AS same FROM orders WHERE customer_id=? AND idempotency_key=?
            """,body,customer,key);
        if (prior.isEmpty()) throw new ResponseStatusException(BAD_REQUEST,"Unknown restaurant");
        if (!Boolean.TRUE.equals(prior.getFirst().get("same")))
            throw new ResponseStatusException(CONFLICT,"Key already used for another request");
        return ResponseEntity.ok(read((UUID)prior.getFirst().get("id"),jwt));
    }

    @GetMapping("/{id}")
    public Map<String,Object> read(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return load(id,jwt,false);
    }

    private Map<String,Object> load(UUID id, Jwt jwt, boolean lock) {
        var rows = db.queryForList("""
            SELECT id,customer_id,restaurant_id,rider_id,total,status,payment_status,created_at,
                   request_body::text AS details FROM orders WHERE id=?
            """ + (lock ? " FOR UPDATE" : ""), id);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Order not found");
        var order = rows.getFirst();
        UUID actor = UUID.fromString(jwt.getSubject());
        boolean allowed = switch (jwt.getClaimAsString("role")) {
            case "CUSTOMER" -> actor.equals(order.get("customer_id"));
            case "RESTAURANT" -> actor.equals(order.get("restaurant_id"));
            case "RIDER" -> actor.equals(order.get("rider_id"));
            case "ADMIN" -> true;
            default -> false;
        };
        if (!allowed) throw new ResponseStatusException(FORBIDDEN,"Access denied");
        try {
            var details = json.readTree((String)order.remove("details"));
            order.put("delivery",details.get("delivery"));
            order.put("items",details.get("items"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return order;
    }

    @Transactional
    @PostMapping("/{id}/status")
    public Map<String,Object> change(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                                      @Valid @RequestBody Change input) {
        var row = load(id,jwt,true);
        State current = State.valueOf((String)row.get("status"));
        current.validate(input.status,jwt.getClaimAsString("role"),"PAID".equals(row.get("payment_status")));
        db.update("UPDATE orders SET status=?,ready_at=CASE WHEN ?='READY' THEN now() ELSE ready_at END WHERE id=?",
                  input.status.name(),input.status.name(),id);
        history(id,UUID.fromString(jwt.getSubject()),input.status);
        return read(id,jwt);
    }

    private void history(UUID id, UUID actor, State status) {
        db.update("INSERT INTO order_history(order_id,actor_id,status) VALUES (?,?,?)",id,actor,status.name());
    }
}
