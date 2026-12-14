package dev.instaclone.api.ratelimit;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Fixed-window limits by rule name, e.g. {@code app.rate-limit.rules.login-ip.limit=10}. */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(Map<String, Rule> rules) {

    public RateLimitProperties {
        rules = rules == null ? Map.of() : Map.copyOf(rules);
    }

    public Rule rule(String name) {
        Rule rule = rules.get(name);
        if (rule == null) {
            throw new IllegalArgumentException("No rate limit rule configured: " + name);
        }
        return rule;
    }

    public record Rule(int limit, Duration window) {
    }
}
