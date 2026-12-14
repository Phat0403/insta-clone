package dev.instaclone.worker.likes;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class LikeCounterPropertiesTest {

    @Test
    void defaultsApplyWhenNothingIsConfigured() {
        LikeCounterProperties properties = bind(Map.of());

        assertThat(properties.flushInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.reconcileInterval()).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.startupReconcileDelay()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void configuredValuesOverrideTheDefaults() {
        LikeCounterProperties properties = bind(Map.of("app.likes.flush-interval", "2s",
                "app.likes.reconcile-interval", "1m", "app.likes.startup-reconcile-delay", "0s"));

        assertThat(properties.flushInterval()).isEqualTo(Duration.ofSeconds(2));
        assertThat(properties.reconcileInterval()).isEqualTo(Duration.ofMinutes(1));
        assertThat(properties.startupReconcileDelay()).isEqualTo(Duration.ZERO);
    }

    private static LikeCounterProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("app.likes", LikeCounterProperties.class);
    }
}
