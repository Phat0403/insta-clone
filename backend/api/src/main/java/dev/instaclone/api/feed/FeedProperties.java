package dev.instaclone.api.feed;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code naive} is the measured baseline (one Postgres query per read). {@code timeline} serves
 * the cached fan-out and rebuilds it from Postgres when it is missing. Rollback is this switch.
 */
@ConfigurationProperties("app.feed")
public record FeedProperties(Strategy strategy) {

    public FeedProperties {
        if (strategy == null) {
            strategy = Strategy.TIMELINE;
        }
    }

    public enum Strategy {
        NAIVE,
        TIMELINE
    }
}
