package com.tomato.live.rider;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@SecurityRequirement(name="bearer")
public class RiderController {
    private final RiderLocations locations;
    RiderController(RiderLocations locations) { this.locations = locations; }

    public record Point(
        @NotNull @DecimalMin("-85.05112878") @DecimalMax("85.05112878") Double lat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {}

    private void requireSelf(UUID id, Jwt jwt) {
        if (!"RIDER".equals(jwt.getClaimAsString("role")) || !id.toString().equals(jwt.getSubject()))
            throw new ResponseStatusException(FORBIDDEN,"Rider identity required");
    }

    @PostMapping("/api/riders/{id}/location")
    public RiderLocations.Location ping(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody Point point) {
        requireSelf(id,jwt);
        return locations.ping(id,point.lat(),point.lng());
    }

    @GetMapping("/api/riders/{id}/location")
    public RiderLocations.Location current(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        requireSelf(id,jwt);
        return locations.current(id);
    }

    @GetMapping("/api/admin/riders/nearby")
    public List<RiderLocations.Candidate> nearby(@Valid @ModelAttribute Point point,
            @RequestParam(defaultValue="3000") int radius_m, @RequestParam(defaultValue="50") int limit) {
        if (radius_m < 1 || radius_m > 20000 || limit < 1 || limit > 1000)
            throw new ResponseStatusException(BAD_REQUEST,"Invalid radius or limit");
        return locations.nearest(point.lat(),point.lng(),radius_m,limit);
    }

    @ExceptionHandler(DataAccessException.class)
    public org.springframework.http.ResponseEntity<?> unavailable() {
        return org.springframework.http.ResponseEntity.status(SERVICE_UNAVAILABLE)
            .body(Map.of("error",Map.of("code",503,"message","Location store unavailable")));
    }
}
