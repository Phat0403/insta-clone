package dev.instaclone.worker.feed;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class FeedWorkerPropertiesTest {

    @Test
    void defaultsApplyWhenNothingIsConfigured() {
        FeedWorkerProperties properties = bind(Map.of("app.feed.unrelated", "x"));

        assertThat(properties.celebrityThreshold()).isEqualTo(10_000);
        assertThat(properties.reclassifyInterval()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.fanoutBatchSize()).isEqualTo(1000);
    }

    @Test
    void configuredValuesOverrideTheDefaults() {
        FeedWorkerProperties properties = bind(Map.of(
                "app.feed.celebrity-threshold", "100",
                "app.feed.reclassify-interval", "30s",
                "app.feed.fanout-batch-size", "50"));

        assertThat(properties.celebrityThreshold()).isEqualTo(100);
        assertThat(properties.reclassifyInterval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.fanoutBatchSize()).isEqualTo(50);
    }

    private static FeedWorkerProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("app.feed", FeedWorkerProperties.class);
    }
}
