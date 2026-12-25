package com.tomato.live.auth;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class EvalController {
    private final JdbcTemplate db;
    private final Tokens tokens;
    private final boolean enabled;

    EvalController(JdbcTemplate db, Tokens tokens, @Value("${ENABLE_EVAL:false}") boolean enabled) {
        this.db = db;
        this.tokens = tokens;
        this.enabled = enabled;
    }

    record Point(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                 @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {}
    record Seed(@NotNull @Min(0) @Max(1000) Integer riders,
                @NotNull @Min(0) @Max(1000) Integer restaurants,
                @NotNull @Min(0) @Max(1000) Integer customers,
                @NotNull @Valid Point near,
                @NotNull @Min(1) @Max(100) Integer rider_capacity) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Actor(UUID id, String token, Integer capacity) {}
    record Result(List<Actor> riders, List<Actor> restaurants, List<Actor> customers) {}

    @Transactional
    @PostMapping("/api/eval/actors")
    public Result seed(@Valid @RequestBody Seed request) {
        if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Evaluation disabled");
        return new Result(create("RIDER", request.riders(), request.near(), request.rider_capacity()),
            create("RESTAURANT", request.restaurants(), request.near(), null),
            create("CUSTOMER", request.customers(), request.near(), null));
    }

    private List<Actor> create(String role, int count, Point point, Integer capacity) {
        var rows = new ArrayList<Object[]>();
        var result = new ArrayList<Actor>();
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            rows.add(new Object[]{id, role, point.lat(), point.lng(), capacity});
            result.add(new Actor(id, tokens.issue(id, role), capacity));
        }
        if (!rows.isEmpty())
            db.batchUpdate("INSERT INTO actors(id,role,lat,lng,capacity) VALUES (?,?,?,?,?)", rows);
        return result;
    }
}
