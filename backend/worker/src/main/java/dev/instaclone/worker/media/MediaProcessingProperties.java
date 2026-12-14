package dev.instaclone.worker.media;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Media pipeline settings ({@code app.media.processing.*}).
 *
 * @param concurrency images decoded and encoded at once; bounds libvips memory on a shared VM
 * @param backfillBatchSize posts enqueued per backfill batch
 * @param backfillPause pause between backfill batches, so the backlog grows slowly
 */
@ConfigurationProperties("app.media.processing")
public record MediaProcessingProperties(int concurrency, int backfillBatchSize, Duration backfillPause) {

    public MediaProcessingProperties {
        if (concurrency < 1 || backfillBatchSize < 1 || backfillPause == null || backfillPause.isNegative()) {
            throw new IllegalStateException("app.media.processing: concurrency and backfill-batch-size must be at least 1, "
                    + "backfill-pause must be set");
        }
    }
}
