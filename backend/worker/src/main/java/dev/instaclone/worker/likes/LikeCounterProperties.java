package dev.instaclone.worker.likes;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Buffered like counts ({@code app.likes.*}).
 *
 * @param flushInterval how often buffered changes are applied; with the flush itself it bounds how
 *     stale a displayed count can be (10 s)
 * @param reconcileInterval how often recently changed posts are recounted from {@code post_likes}
 * @param startupReconcileDelay when, after start, every post is recounted once
 */
@ConfigurationProperties("app.likes")
public record LikeCounterProperties(Duration flushInterval, Duration reconcileInterval, Duration startupReconcileDelay) {

    public LikeCounterProperties {
        flushInterval = flushInterval == null ? Duration.ofSeconds(5) : flushInterval;
        reconcileInterval = reconcileInterval == null ? Duration.ofMinutes(10) : reconcileInterval;
        startupReconcileDelay = startupReconcileDelay == null ? Duration.ofSeconds(30) : startupReconcileDelay;
    }
}
