package dev.instaclone.api.feed;

import dev.instaclone.api.post.PostView;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Home feed. {@code app.feed.strategy} selects the baseline query or the timeline cache; both
 * return the same page shape. Timed as {@code feed.read} (tag {@code strategy}).
 */
@Service
public class FeedService {

    private static final Logger log = LoggerFactory.getLogger(FeedService.class);

    private final FeedProperties properties;
    private final NaiveFeed naive;
    private final TimelineFeed timelines;
    private final ObservationRegistry observations;
    private final MeterRegistry meters;

    public FeedService(FeedProperties properties, NaiveFeed naive, TimelineFeed timelines,
            ObservationRegistry observations, MeterRegistry meters) {
        this.properties = properties;
        this.naive = naive;
        this.timelines = timelines;
        this.observations = observations;
        this.meters = meters;
    }

    @Transactional(readOnly = true)
    public FeedPage read(long readerId, dev.instaclone.common.page.KeysetCursor cursor, int limit) {
        if (properties.strategy() == FeedProperties.Strategy.TIMELINE) {
            try {
                return timed("timeline", () -> timelines.page(readerId, cursor, limit));
            } catch (TimelineUnavailable unavailable) {
                meters.counter("feed.timeline.fallback").increment();
                log.warn("timeline unavailable, reading the feed from Postgres: {}", unavailable.getCause().toString());
            }
        }
        return timed("naive", () -> naive.page(readerId, cursor, limit));
    }

    private FeedPage timed(String strategy, Supplier<FeedPage> read) {
        Observation observation = Observation.createNotStarted("feed.read", observations)
                .lowCardinalityKeyValue("strategy", strategy);
        return observation.observe(() -> {
            FeedPage page = read.get();
            observation.highCardinalityKeyValue("feed.items", Integer.toString(page.items().size()));
            return page;
        });
    }

    public record FeedPage(List<PostView> items, String nextCursor) {
    }
}
