package com.tomato.live.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "tomato.limits.enabled", matchIfMissing = true)
@EnableConfigurationProperties(RateLimits.Policy.class)
class RateLimits implements WebMvcConfigurer, HandlerInterceptor {
    @ConfigurationProperties("tomato.limits")
    record Policy(int seconds, int auth, int orders, int location, int support, int general) {
        Policy {
            if (Math.min(Math.min(seconds, auth), Math.min(orders, location)) < 1
                    || support < 1 || general < 1)
                throw new IllegalArgumentException("Rate limits and window must be positive");
        }
    }

    // Zero admits the request. A positive result is the remaining wait in milliseconds.
    private static final DefaultRedisScript<Long> TAKE = new DefaultRedisScript<>("""
        local count = tonumber(redis.call('GET', KEYS[1]) or '0')
        local ttl = redis.call('PTTL', KEYS[1])
        if ttl < 0 then
            redis.call('SET', KEYS[1], 1, 'EX', ARGV[2])
        elseif count >= tonumber(ARGV[1]) then
            return math.max(1, ttl)
        else
            redis.call('INCR', KEYS[1])
        end
        return 0
        """, Long.class);

    private final StringRedisTemplate redis;
    private final Errors errors;
    private final Policy policy;

    RateLimits(StringRedisTemplate redis, Errors errors, Policy policy) {
        this.redis = redis;
        this.errors = errors;
        this.policy = policy;
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**")
            .excludePathPatterns("/api/health", "/api/eval/actors", "/api/payments/webhook");
    }

    @Override public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler)
            throws IOException {
        if (req.getDispatcherType() != DispatcherType.REQUEST || "OPTIONS".equals(req.getMethod()))
            return true;

        String route = req.getMethod() + " " + req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return switch (route) {
            case "POST /api/auth/login", "POST /api/auth/register" ->
                allow("auth", req.getRemoteAddr(), policy.auth(), res);
            case "POST /api/orders" -> allow("orders", req.getRemoteUser(), policy.orders(), res);
            case "POST /api/riders/{id}/location" ->
                allow("location", req.getRemoteUser(), policy.location(), res);
            case "POST /api/support/ask" -> allow("support", req.getRemoteUser(), policy.support(), res);
            default -> allow("general", req.getRemoteUser(), policy.general(), res);
        };
    }

    private boolean allow(String group, String identity, int limit, HttpServletResponse res)
            throws IOException {
        if (identity == null) return true; // Security handles unauthenticated requests.
        try {
            long wait = take(group, identity, limit);
            if (wait == 0) return true;
            res.setHeader("Retry-After", Long.toString((wait + 999) / 1000));
            errors.send(res, 429, "Too many requests");
            return false;
        } catch (DataAccessException unavailable) {
            LoggerFactory.getLogger(RateLimits.class).warn("Rate limit unavailable for {}", group);
            return true;
        }
    }

    long take(String group, String identity, int limit) {
        String key = "tomato:limits:v1:" + group + ":" + identity;
        return Objects.requireNonNull(redis.execute(TAKE, List.of(key),
            Integer.toString(limit), Integer.toString(policy.seconds())));
    }
}
