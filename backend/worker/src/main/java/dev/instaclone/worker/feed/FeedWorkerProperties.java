package dev.instaclone.worker.feed;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Delivery settings ({@code app.feed.*}).
 *
 * @param fanoutBatchSize followers per Valkey round trip during fan-out
 * @param celebrityThreshold follower count from which an author becomes a pull author; demoted
 *     again below 90% of it
 * @param reclassifyInterval how often authors are reclassified against the threshold
 */
@ConfigurationProperties("app.feed")
public record FeedWorkerProperties(Integer fanoutBatchSize, Integer celebrityThreshold, Duration reclassifyInterval) {

    public FeedWorkerProperties {
        fanoutBatchSize = fanoutBatchSize == null ? 1000 : fanoutBatchSize;
        celebrityThreshold = celebrityThreshold == null ? 10_000 : celebrityThreshold;
        reclassifyInterval = reclassifyInterval == null ? Duration.ofMinutes(5) : reclassifyInterval;
        if (fanoutBatchSize < 1 || celebrityThreshold < 1) {
            throw new IllegalStateException("app.feed: fanout-batch-size and celebrity-threshold must be at least 1");
        }
    }
}
