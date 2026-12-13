package dev.instaclone.api.health;

import dev.instaclone.common.health.TimeBoundedCheck;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

/** Valkey readiness, registered as health contributor {@code cache}; a bounded PING. */
@Component("cacheHealthIndicator")
public class CacheHealthIndicator implements HealthIndicator {

    private final RedisConnectionFactory connectionFactory;
    private final Duration deadline;

    public CacheHealthIndicator(RedisConnectionFactory connectionFactory,
            @Value("${app.health.check-timeout:3s}") Duration deadline) {
        this.connectionFactory = connectionFactory;
        this.deadline = deadline;
    }

    @Override
    public Health health() {
        boolean up = TimeBoundedCheck.passes(() -> {
            try (RedisConnection connection = connectionFactory.getConnection()) {
                return "PONG".equalsIgnoreCase(connection.ping());
            }
        }, deadline);
        return up ? Health.up().build() : Health.down().build();
    }
}
