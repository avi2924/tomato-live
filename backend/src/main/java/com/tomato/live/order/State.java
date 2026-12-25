package com.tomato.live.order;

import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

enum State {
    PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, CANCELLED;

    void validate(State next, String role, boolean paid) {
        boolean legal = switch (this) {
            case PLACED -> next == ACCEPTED || next == CANCELLED;
            case ACCEPTED -> next == READY || next == CANCELLED;
            case READY -> next == PICKED_UP || next == CANCELLED;
            case PICKED_UP -> next == DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
        if (!legal) throw new ResponseStatusException(CONFLICT,"Illegal order transition");
        boolean permitted = switch (next) {
            case ACCEPTED, READY -> role.equals("RESTAURANT");
            case PICKED_UP, DELIVERED -> role.equals("RIDER");
            case CANCELLED -> role.equals("ADMIN") || (this == PLACED && role.equals("CUSTOMER"))
                || (this == ACCEPTED && role.equals("RESTAURANT"));
            default -> false;
        };
        if (!permitted) throw new ResponseStatusException(FORBIDDEN,"Role cannot perform this transition");
        if (next == ACCEPTED && !paid) throw new ResponseStatusException(CONFLICT,"Payment required");
    }
}
