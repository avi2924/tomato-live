package com.tomato.live.dispatch;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.FORBIDDEN;

@RestController
@RequestMapping("/api/riders/{id}/offers")
@SecurityRequirement(name="bearer")
public class DispatchController {
    private final DispatchService service;
    private final JdbcTemplate db;

    DispatchController(DispatchService service, JdbcTemplate db) {
        this.service = service;
        this.db = db;
    }

    private void check(UUID id, Jwt jwt) {
        if (!"RIDER".equals(jwt.getClaimAsString("role")) || !id.toString().equals(jwt.getSubject()))
            throw new ResponseStatusException(FORBIDDEN,"Rider identity required");
    }

    @GetMapping
    public Map<String,Object> list(@PathVariable UUID id,@AuthenticationPrincipal Jwt jwt) {
        check(id,jwt);
        return Map.of("offers",db.queryForList("""
            SELECT offer_id,order_id FROM rider_offers
            WHERE rider_id=? AND status='PENDING' AND expires_at>clock_timestamp() ORDER BY expires_at
            """,id));
    }

    @GetMapping("/route")
    public Map<String,Object> route(@PathVariable UUID id,@AuthenticationPrincipal Jwt jwt) {
        check(id,jwt);
        // A pending, expired or cancelled companion must never appear as a live batch.
        var routes = db.queryForList("""
            SELECT a.restaurant_id,
              CASE WHEN f.own_drop_first THEN a.id ELSE b.id END AS first_order_id,
              CASE WHEN f.own_drop_first THEN b.id ELSE a.id END AS second_order_id
            FROM rider_offers f JOIN orders a ON a.id=f.order_id
            JOIN orders b ON b.id=f.paired_order_id
            WHERE f.rider_id=? AND f.status='ACCEPTED' AND a.rider_id=f.rider_id
              AND b.rider_id=f.rider_id AND a.status IN ('READY','PICKED_UP')
              AND b.status IN ('READY','PICKED_UP')
            """,id);
        return Map.of("batches",routes);
    }

    @PostMapping("/{offerId}/accept")
    public Map<String,Object> accept(@PathVariable UUID id,@PathVariable UUID offerId,@AuthenticationPrincipal Jwt jwt) {
        check(id,jwt);
        return service.accept(id,offerId);
    }
}
