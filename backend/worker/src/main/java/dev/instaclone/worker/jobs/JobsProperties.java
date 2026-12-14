package dev.instaclone.worker.jobs;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Job runner settings ({@code app.jobs.*}).
 *
 * @param enabled whether this worker claims jobs at all
 * @param batchSize jobs claimed per poll
 * @param pollInterval sleep after a poll that did not fill a batch
 * @param concurrency handlers running at once (virtual threads)
 * @param shutdownGrace how long in-flight handlers may finish on shutdown
 * @param retryBase first retry delay; doubles per attempt
 * @param retryCap longest retry delay
 * @param retention how long succeeded jobs are kept
 */
@ConfigurationProperties("app.jobs")
public record JobsProperties(boolean enabled, int batchSize, Duration pollInterval, int concurrency,
        Duration shutdownGrace, Duration retryBase, Duration retryCap, Duration retention) {
}
