package com.tomato.live.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@SecurityRequirement(name="bearer")
public class SupportController {
    private final SupportTools tools;
    private final ToolRouter router;

    SupportController(SupportTools tools,ToolRouter router) {
        this.tools=tools;
        this.router=router;
    }

    public record Question(@NotNull @JsonAlias("orderId") UUID order_id,
                           @NotBlank @Size(max=500) @JsonAlias({"message","query"}) String question) {}

    private SupportTools.Caller caller(Jwt jwt) {
        return new SupportTools.Caller(UUID.fromString(jwt.getSubject()),jwt.getClaimAsString("role"));
    }

    @PostMapping("/api/support/ask")
    public SupportTools.Answer ask(@Valid @RequestBody Question input,@AuthenticationPrincipal Jwt jwt) {
        var actor=caller(jwt);
        tools.authorize(input.order_id(),actor);
        return tools.execute(input.order_id(),actor,router.select(input.question()));
    }

    @GetMapping("/api/admin/orders/{id}/delay")
    public SupportTools.Answer delay(@PathVariable UUID id,@AuthenticationPrincipal Jwt jwt) {
        return tools.execute(id,caller(jwt),new ToolRouter.Choice(ToolRouter.Tool.explain_delay,"ops"));
    }
}
