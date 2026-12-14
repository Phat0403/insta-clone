package dev.instaclone.api.ratelimit;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counters in Valkey: key {@code rl:<rule>:<key>:<window index>}, incremented and
 * given an expiry atomically by a Lua script.
 *
 * <p>Fails open: if Valkey is unreachable the request is allowed, a warning is logged and
 * {@code auth.rate_limiter.errors} is incremented. Valkey is allowed to be lost, and Argon2's cost
 * already bounds how fast passwords can be guessed.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;
    private final Counter errors;
    private final Clock clock;

    public RateLimiter(StringRedisTemplate redis, RateLimitProperties properties, MeterRegistry meters, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.errors = Counter.builder("auth.rate_limiter.errors")
                .description("Rate limiter calls that failed open because Valkey was unavailable")
                .register(meters);
        this.clock = clock;
    }

    /** Counts this request and allows it while the window holds at most {@code limit} requests. */
    public Decision consume(String ruleName, String key) {
        RateLimitProperties.Rule rule = properties.rule(ruleName);
        Window window = window(rule);
        try {
            Long count = redis.execute(INCREMENT, List.of(redisKey(ruleName, key, window)),
                    String.valueOf(rule.window().toSeconds()));
            return count != null && count > rule.limit() ? Decision.blocked(window.remaining()) : Decision.ALLOWED;
        } catch (RuntimeException e) {
            return failOpen(ruleName, e);
        }
    }

    /** Read-only check: blocked once the window already holds {@code limit} counted events. */
    public Decision check(String ruleName, String key) {
        RateLimitProperties.Rule rule = properties.rule(ruleName);
        Window window = window(rule);
        try {
            String count = redis.opsForValue().get(redisKey(ruleName, key, window));
            return count != null && Long.parseLong(count) >= rule.limit()
                    ? Decision.blocked(window.remaining())
                    : Decision.ALLOWED;
        } catch (RuntimeException e) {
            return failOpen(ruleName, e);
        }
    }

    /** Counts an event (such as a failed login) without deciding anything. */
    public void record(String ruleName, String key) {
        consume(ruleName, key);
    }

    private Decision failOpen(String ruleName, RuntimeException e) {
        errors.increment();
        log.warn("Rate limiter unavailable, allowing request (rule={}): {}", ruleName, e.toString());
        return Decision.ALLOWED;
    }

    private Window window(RateLimitProperties.Rule rule) {
        long windowSeconds = rule.window().toSeconds();
        long now = clock.instant().getEpochSecond();
        long index = now / windowSeconds;
        return new Window(index, Duration.ofSeconds((index + 1) * windowSeconds - now));
    }

    private static String redisKey(String rule, String key, Window window) {
        return "rl:" + rule + ":" + key + ":" + window.index();
    }

    private record Window(long index, Duration remaining) {
    }

    public record Decision(boolean allowed, Duration retryAfter) {

        static final Decision ALLOWED = new Decision(true, Duration.ZERO);

        static Decision blocked(Duration retryAfter) {
            return new Decision(false, retryAfter);
        }
    }
}
