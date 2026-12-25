package com.tomato.live.auth;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class AuthController {
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords;
    private final Tokens tokens;

    AuthController(JdbcTemplate db, BCryptPasswordEncoder passwords, Tokens tokens) {
        this.db = db;
        this.passwords = passwords;
        this.tokens = tokens;
    }

    record Credentials(@NotBlank @Email @Size(max=254) String email,
                       @NotBlank @Size(min=8,max=72) String password) {
        String normalized() {
            if (password.getBytes(StandardCharsets.UTF_8).length > 72)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password exceeds 72 bytes");
            return email.toLowerCase(Locale.ROOT);
        }
    }
    record Session(UUID id, String role, String token) {}
    record Identity(String id, String role) {}

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    Session register(@Valid @RequestBody Credentials input) {
        String email = input.normalized();
        UUID id = UUID.randomUUID();
        int rows = db.update("""
            INSERT INTO actors(id,role,email,password_hash) VALUES (?,'CUSTOMER',?,?)
            ON CONFLICT (email) DO NOTHING
            """, id, email, passwords.encode(input.password()));
        if (rows == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        return new Session(id, "CUSTOMER", tokens.issue(id, "CUSTOMER"));
    }

    @PostMapping("/auth/login")
    Session login(@Valid @RequestBody Credentials input) {
        var rows = db.queryForList("SELECT id,role,password_hash FROM actors WHERE email=?", input.normalized());
        if (rows.isEmpty() || !passwords.matches(input.password(), (String) rows.getFirst().get("password_hash")))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        UUID id = (UUID) rows.getFirst().get("id");
        String role = (String) rows.getFirst().get("role");
        return new Session(id, role, tokens.issue(id, role));
    }

    @SecurityRequirement(name="bearer")
    @GetMapping("/auth/me")
    Identity me(@AuthenticationPrincipal Jwt jwt) {
        return new Identity(jwt.getSubject(), jwt.getClaimAsString("role"));
    }

    @SecurityRequirement(name="bearer")
    @GetMapping("/admin/counts")
    List<Map<String,Object>> counts() {
        return db.queryForList("SELECT role, count(*) AS total FROM actors GROUP BY role");
    }
}
