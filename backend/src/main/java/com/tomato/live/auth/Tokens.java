package com.tomato.live.auth;

import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

@Service
class Tokens {
    private final JwtEncoder encoder;
    Tokens(JwtEncoder encoder) { this.encoder = encoder; }

    String issue(UUID id, String role) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("tomato-live").subject(id.toString())
            .issuedAt(now).expiresAt(now.plusSeconds(86400)).claim("role", role).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
