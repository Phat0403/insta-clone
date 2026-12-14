package dev.instaclone.api.like;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class LikePropertiesTest {

    @Test
    void bufferedByDefaultAndSwitchableOff() {
        assertThat(bind(Map.of()).buffered()).isTrue();
        assertThat(bind(Map.of("app.likes.buffered", "false")).buffered()).isFalse();
    }

    private static LikeProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("app.likes", LikeProperties.class);
    }
}
