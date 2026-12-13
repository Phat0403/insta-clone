package dev.instaclone.common.health;

import java.sql.Connection;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Database readiness, registered as health contributor {@code database}. Replaces Spring Boot's
 * default {@code db} indicator, which validates without a timeout and can hang while the
 * database is unreachable. Reports no details so nothing about the connection can leak.
 */
@Component("databaseHealthIndicator")
public class DatabaseHealthIndicator implements HealthIndicator {

    private final DataSource dataSource;
    private final Duration deadline;

    public DatabaseHealthIndicator(DataSource dataSource,
            @Value("${app.health.check-timeout:3s}") Duration deadline) {
        this.dataSource = dataSource;
        this.deadline = deadline;
    }

    @Override
    public Health health() {
        int validSeconds = (int) Math.max(1, deadline.toSeconds());
        boolean up = TimeBoundedCheck.passes(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return connection.isValid(validSeconds);
            }
        }, deadline);
        return up ? Health.up().build() : Health.down().build();
    }
}
