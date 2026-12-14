package dev.instaclone.api.feed;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.api.post.PostView;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.test.DockerControl;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedValkey;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** Timeline reads: rebuild after cache loss, lazy hiding, pages past the cached window, Valkey down. */
class TimelineFeedIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    TimelineStore timelines;

    @Autowired
    NaiveFeed naive;

    @Autowired
    MeterRegistry meters;

    @Test
    void flushingTheTimelineRebuildsTheNaiveFeedAndOnlyOnTheFirstRead() {
        TestAccount reader = signup();
        long author = insertUser();
        follow(reader, author);
        for (int i = 0; i < 5; i++) {
            insertPost(author);
        }
        long readerId = Long.parseLong(reader.id());

        List<String> first = ids(feed(reader, ""));
        assertThat(first).containsExactlyElementsOf(naiveIds(readerId));
        double rebuilds = meters.counter("feed.timeline.rebuild").count();

        timelines.delete(readerId);
        assertThat(ids(feed(reader, ""))).containsExactlyElementsOf(first);
        assertThat(meters.counter("feed.timeline.rebuild").count()).isEqualTo(rebuilds + 1);

        assertThat(ids(feed(reader, ""))).containsExactlyElementsOf(first);
        assertThat(meters.counter("feed.timeline.rebuild").count()).isEqualTo(rebuilds + 1);
    }

    @Test
    void unfollowAndDeleteDropPostsOnTheNextRead() {
        TestAccount reader = signup();
        long author = insertUser();
        follow(reader, author);
        long kept = insertPost(author);
        long removed = insertPost(author);
        assertThat(ids(feed(reader, ""))).containsExactly(Long.toString(removed), Long.toString(kept));

        jdbc.update("delete from posts where id = ?", removed);
        jdbc.update("update users set post_count = post_count - 1 where id = ?", author);
        unfollow(reader, author);

        assertThat(ids(feed(reader, ""))).isEmpty();
        assertThat(meters.counter("feed.lazy.cleanup").count()).isPositive();
    }

    @Test
    void pagingPastTheCachedWindowReturnsEveryPostOnce() {
        TestAccount reader = signup();
        long author = insertUser();
        follow(reader, author);
        List<String> newestFirst = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            newestFirst.addFirst(Long.toString(insertPost(i % 2 == 0 ? Long.parseLong(reader.id()) : author)));
        }
        double rebuilds = meters.counter("feed.timeline.rebuild").count();

        List<String> seen = new ArrayList<>();
        String query = "?limit=50";
        for (int page = 0; page < 8; page++) {
            JsonNode body = feed(reader, query);
            body.get("items").valueStream().map(item -> item.get("id").asString()).forEach(seen::add);
            JsonNode next = body.get("nextCursor");
            if (page < 7) {
                assertThat(next.isNull()).isFalse();
                query = "?limit=50&cursor=" + next.asString();
            } else {
                assertThat(next.isNull()).isTrue();
            }
        }

        assertThat(seen).containsExactlyElementsOf(newestFirst);
        assertThat(meters.counter("feed.timeline.rebuild").count()).isEqualTo(rebuilds + 1);
    }

    @Test
    void aPausedValkeyStillReturnsTheFeed() {
        TestAccount reader = signup();
        long author = insertUser();
        follow(reader, author);
        long post = insertPost(author);
        double fallbacks = meters.counter("feed.timeline.fallback").count();
        DockerControl.pause(SharedValkey.VALKEY);
        try {
            assertThat(ids(feed(reader, ""))).containsExactly(Long.toString(post));
            assertThat(meters.counter("feed.timeline.fallback").count()).isGreaterThan(fallbacks);
        } finally {
            DockerControl.unpause(SharedValkey.VALKEY);
        }
    }

    @Test
    void aFollowEnqueuesOneBackfillAndARepeatedFollowNone() {
        TestAccount follower = signup();
        TestAccount followee = signup();
        String backfills = "select count(*) from jobs where type = 'feed.backfill' "
                + "and (payload->>'followerId')::bigint = ? and (payload->>'followeeId')::bigint = ?";

        for (int i = 0; i < 2; i++) {
            assertThat(Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/users/" + followee.username() + "/follow")))
                    .header("Authorization", "Bearer " + follower.accessToken())
                    .PUT(HttpRequest.BodyPublishers.noBody())
                    .build()).statusCode()).isEqualTo(200);
        }

        assertThat(jdbc.queryForObject(backfills, Integer.class, Long.parseLong(follower.id()),
                Long.parseLong(followee.id()))).isEqualTo(1);
    }

    private List<String> naiveIds(long readerId) {
        return naive.page(readerId, null, 20).items().stream().map(PostView::id).toList();
    }

    private void follow(TestAccount follower, long followee) {
        long followerId = Long.parseLong(follower.id());
        jdbc.update("insert into follows (follower_id, followee_id, created_at) values (?, ?, now())", followerId,
                followee);
        jdbc.update("update users set following_count = following_count + 1 where id = ?", followerId);
        jdbc.update("update users set follower_count = follower_count + 1 where id = ?", followee);
    }

    private void unfollow(TestAccount follower, long followee) {
        long followerId = Long.parseLong(follower.id());
        jdbc.update("delete from follows where follower_id = ? and followee_id = ?", followerId, followee);
        jdbc.update("update users set following_count = following_count - 1 where id = ?", followerId);
        jdbc.update("update users set follower_count = follower_count - 1 where id = ?", followee);
    }

    private long insertPost(long authorId) {
        long id = ids.next();
        jdbc.update("insert into posts (id, author_id, caption, created_at) values (?, ?, 'p', now())", id, authorId);
        jdbc.update("update users set post_count = post_count + 1 where id = ?", authorId);
        return id;
    }

    private JsonNode feed(TestAccount reader, String query) {
        var response = getAuthenticated("/api/v1/feed" + query, reader.accessToken());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response);
    }

    private static List<String> ids(JsonNode page) {
        return page.get("items").valueStream().map(item -> item.get("id").asString()).toList();
    }
}
