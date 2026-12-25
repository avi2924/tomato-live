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

    @PostMapping("/{offerId}/accept")
    public Map<String,Object> accept(@PathVariable UUID id,@PathVariable UUID offerId,@AuthenticationPrincipal Jwt jwt) {
        check(id,jwt);
        return service.accept(id,offerId);
    }
}
