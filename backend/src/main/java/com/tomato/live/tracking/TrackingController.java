package com.tomato.live.tracking;

import com.tomato.live.tracking.TrackingService.Snapshot;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@SecurityRequirement(name="bearer")
public class TrackingController {
    private final TrackingService service;
    private final Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();

    public TrackingController(TrackingService service) {
        this.service = service;
        timer.scheduleWithFixedDelay(this::refresh,500,500,TimeUnit.MILLISECONDS);
    }

    private class Client {
        final SseEmitter stream = new SseEmitter(30L*60*1000);
        final AtomicBoolean sending = new AtomicBoolean();
        final Instant expiry;
        volatile Snapshot previous;
        long heartbeat;
        Client(Instant expiry) {
            this.expiry = expiry;
            stream.onCompletion(() -> clients.remove(this));
            stream.onError(e -> clients.remove(this));
            stream.onTimeout(this::close);
        }
        void close() {
            if (clients.remove(this)) stream.complete();
        }
        void send(Snapshot next) {
            try {
                if (!next.equals(previous)) {
                    String name = previous == null ? "snapshot" :
                        !previous.status().equals(next.status()) ? "order_status" : "rider_location";
                    stream.send(SseEmitter.event().name(name).data(next,MediaType.APPLICATION_JSON));
                    previous = next;
                } else if (System.nanoTime() < heartbeat) return;
                else stream.send(SseEmitter.event().comment("heartbeat"));
                heartbeat = System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                if (next.ended()) close();
            } catch (IOException | IllegalStateException ex) {
                clients.remove(this);
            } finally {
                sending.set(false);
            }
        }
    }

    // A disconnected stream cannot accept a JSON error body.
    @ExceptionHandler(IOException.class)
    void disconnected(IOException error, jakarta.servlet.http.HttpServletResponse response) {
        if (!response.isCommitted()) response.setStatus(503);
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    ResponseEntity<?> denied(org.springframework.web.server.ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("error",Map.of("code",ex.getStatusCode().value(),"message",ex.getReason())));
    }

    @GetMapping(value="/api/orders/{id}/track",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> track(@PathVariable UUID id,@AuthenticationPrincipal Jwt jwt) {
        Snapshot first = service.authorized(id,UUID.fromString(jwt.getSubject()),jwt.getClaimAsString("role"));
        Client c = new Client(jwt.getExpiresAt());
        c.sending.set(true);
        clients.add(c);
        c.send(first);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("X-Accel-Buffering","no").contentType(MediaType.TEXT_EVENT_STREAM).body(c.stream);
    }

    // One snapshot per watched order per tick. Slow clients skip ticks rather than queue writes.
    private void refresh() {
        try {
            Map<UUID,List<Client>> watchers = new HashMap<>();
            for (Client c : clients) {
                if (!Instant.now().isBefore(c.expiry)) c.close();
                else if (c.previous != null && !c.sending.get())
                    watchers.computeIfAbsent(c.previous.order_id(),ignored -> new ArrayList<>()).add(c);
            }
            if (watchers.isEmpty()) return;
            for (var order : service.orders(watchers.keySet())) {
                Snapshot next = service.snapshot(order);
                for (Client c : watchers.remove(order.id()))
                    if (c.sending.compareAndSet(false,true)) writers.submit(() -> c.send(next));
            }
            watchers.values().forEach(list -> list.forEach(Client::close));
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(getClass()).warn("Tracking refresh failed",e);
            clients.forEach(Client::close);
        }
    }

    @PreDestroy void shutdown() {
        timer.shutdownNow();
        clients.forEach(Client::close);
        writers.shutdownNow();
    }
}
