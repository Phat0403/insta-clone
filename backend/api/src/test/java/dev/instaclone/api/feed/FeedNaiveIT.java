package dev.instaclone.api.feed;

import org.springframework.test.context.TestPropertySource;

/** The same feed tests against {@code app.feed.strategy=naive}, the rollback path. */
@TestPropertySource(properties = "app.feed.strategy=naive")
class FeedNaiveIT extends FeedIT {
}
