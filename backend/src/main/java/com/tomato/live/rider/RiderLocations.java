package com.tomato.live.rider;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@EnableScheduling
public class RiderLocations {
    public record Location(UUID id, boolean online, Double lat, Double lng, Long last_seen_ms) {}
    public record Candidate(UUID id, double distance_m) {}

    private final StringRedisTemplate redis;
    private final List<String> keys;

    public RiderLocations(StringRedisTemplate redis,
            @Value("${tomato.location-prefix:tomato:{riders}}") String prefix) {
        this.redis = redis;
        keys = List.of(prefix+":geo", prefix+":seen", prefix+":positions");
    }

    // Use Redis time on every instance. All three keys share one Redis Cluster slot.
    private static final String TIME = """
        local t = redis.call('TIME')
        local now = tonumber(t[1])*1000 + math.floor(tonumber(t[2])/1000)
        local cutoff = now - 60000
        """;
    private static final DefaultRedisScript<Long> PING = new DefaultRedisScript<>(TIME + """
        redis.call('GEOADD', KEYS[1], ARGV[3], ARGV[2], ARGV[1])
        redis.call('ZADD', KEYS[2], now, ARGV[1])
        redis.call('HSET', KEYS[3], ARGV[1], ARGV[2]..','..ARGV[3])
        return now
        """, Long.class);

    private static final DefaultRedisScript<String> GET = new DefaultRedisScript<>(TIME + """
        local seen = redis.call('ZSCORE', KEYS[2], ARGV[1])
        if not seen or tonumber(seen) <= cutoff then return nil end
        local pos = redis.call('HGET', KEYS[3], ARGV[1])
        if not pos then return nil end
        return pos..','..seen
        """, String.class);

    private static final DefaultRedisScript<List> SEARCH = new DefaultRedisScript<>(TIME + """
        local matches = redis.call('GEOSEARCH', KEYS[1], 'FROMLONLAT', ARGV[1], ARGV[2],
            'BYRADIUS', ARGV[3], 'm', 'ASC', 'WITHDIST')
        local result = {}
        for _, pair in ipairs(matches) do
            local seen = redis.call('ZSCORE', KEYS[2], pair[1])
            if seen and tonumber(seen) > cutoff then
                table.insert(result, pair[1]..','..pair[2])
                if #result >= tonumber(ARGV[4]) then break end
            end
        end
        return result
        """, List.class);

    // Selection and removal are atomic so a fresh ping cannot be deleted by a stale scan.
    private static final DefaultRedisScript<Long> PRUNE = new DefaultRedisScript<>(TIME + """
        local stale = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', cutoff, 'LIMIT', 0, 500)
        if #stale > 0 then
            redis.call('ZREM', KEYS[1], unpack(stale))
            redis.call('ZREM', KEYS[2], unpack(stale))
            redis.call('HDEL', KEYS[3], unpack(stale))
        end
        return #stale
        """, Long.class);

    public Location ping(UUID id, double lat, double lng) {
        Long time = redis.execute(PING,keys,id.toString(),Double.toString(lat),Double.toString(lng));
        return new Location(id,true,lat,lng,time);
    }

    public Location current(UUID id) {
        String row = redis.execute(GET,keys,id.toString());
        if (row == null) return new Location(id,false,null,null,null);
        String[] fields = row.split(",");
        return new Location(id,true,Double.valueOf(fields[0]),Double.valueOf(fields[1]),Long.valueOf(fields[2]));
    }

    public List<Candidate> nearest(double lat, double lng, int radiusMeters, int limit) {
        List<?> rows = redis.execute(SEARCH,keys,Double.toString(lng),Double.toString(lat),
            Integer.toString(radiusMeters),Integer.toString(limit));
        return rows.stream().map(row -> {
            String[] fields = row.toString().split(",");
            return new Candidate(UUID.fromString(fields[0]),Double.parseDouble(fields[1]));
        }).toList();
    }

    @Scheduled(fixedDelay=5000)
    public void cleanOffline() {
        redis.execute(PRUNE,keys);
    }
}
