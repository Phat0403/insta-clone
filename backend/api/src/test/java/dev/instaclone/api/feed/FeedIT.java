package dev.instaclone.api.feed;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.api.SqlStatementCounter;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.page.KeysetCursor;
import dev.instaclone.common.test.Http;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

@Import(SqlStatementCounter.Config.class)
class FeedIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    SqlStatementCounter sqlStatements;

    @Autowired
    MeterRegistry meters;

    @Test
    void containsOwnAndFollowedPostsNewestFirstOnly() {
        TestAccount a = signup();
        long b = insertUser();
        long c = insertUser();
        long d = insertUser();
        follow(a, b);
        follow(a, c);
        List<String> expected = new ArrayList<>();
        for (long author : List.of(b, d, Long.parseLong(a.id()), c, d, b)) {
            long post = insertPost(author);
            if (author != d) {
                expected.addFirst(Long.toString(post));
            }
        }

        assertThat(ids(feed(a, ""))).containsExactlyElementsOf(expected);
    }

    @Test
    void pagesThroughFortyFivePostsWithoutGapsOrDuplicates() {
        TestAccount a = signup();
        long b = insertUser();
        follow(a, b);
        List<String> newestFirst = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            newestFirst.addFirst(Long.toString(insertPost(i % 3 == 0 ? Long.parseLong(a.id()) : b)));
        }

        JsonNode page1 = feed(a, "");
        JsonNode page2 = feed(a, "?cursor=" + page1.get("nextCursor").asString());
        JsonNode page3 = feed(a, "?cursor=" + page2.get("nextCursor").asString());

        assertThat(ids(page1)).containsExactlyElementsOf(newestFirst.subList(0, 20));
        assertThat(ids(page2)).containsExactlyElementsOf(newestFirst.subList(20, 40));
        assertThat(ids(page3)).containsExactlyElementsOf(newestFirst.subList(40, 45));
        assertThat(page3.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void newPostsBetweenPagesAreNotRepeatedAndDeletedPostsDisappear() {
        TestAccount a = signup();
        long b = insertUser();
        follow(a, b);
        List<Long> newestFirst = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            newestFirst.addFirst(insertPost(b));
        }
        JsonNode page1 = feed(a, "");

        insertPost(b);
        long deleted = newestFirst.get(22);
        jdbc.update("delete from posts where id = ?", deleted);
        JsonNode page2 = feed(a, "?cursor=" + page1.get("nextCursor").asString());

        assertThat(ids(page2)).containsExactly(newestFirst.subList(20, 25).stream()
                .filter(id -> id != deleted).map(String::valueOf).toArray(String[]::new));
    }

    @Test
    void likedStateIsPerReader() {
        TestAccount a = signup();
        TestAccount other = signup();
        long b = insertUser();
        follow(a, b);
        follow(other, b);
        long post = insertPost(b);
        assertThat(Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + post + "/like")))
                .header("Authorization", "Bearer " + a.accessToken())
                .PUT(HttpRequest.BodyPublishers.noBody())
                .build()).statusCode()).isEqualTo(200);

        JsonNode mine = feed(a, "").get("items").get(0);
        JsonNode theirs = feed(other, "").get("items").get(0);

        assertThat(mine.get("likeCount").asLong()).isEqualTo(1);
        assertThat(mine.get("likedByMe").asBoolean()).isTrue();
        assertThat(theirs.get("likeCount").asLong()).isEqualTo(1);
        assertThat(theirs.get("likedByMe").asBoolean()).isFalse();
    }

    @Test
    void aNewUserGetsAnEmptyFeed() {
        JsonNode empty = feed(signup(), "");

        assertThat(empty.get("items")).isEmpty();
        assertThat(empty.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void rejectsBadRequests() {
        TestAccount a = signup();
        long b = insertUser();
        follow(a, b);
        long post = insertPost(b);
        String forged = new KeysetCursor(123, post).encode();

        assertProblem(getAuthenticated("/api/v1/feed?limit=200", a.accessToken()), 400, "/problems/invalid-page-size");
        assertProblem(getAuthenticated("/api/v1/feed?cursor=garbage", a.accessToken()), 400, "/problems/invalid-cursor");
        assertProblem(getAuthenticated("/api/v1/feed?cursor=" + forged, a.accessToken()), 400, "/problems/invalid-cursor");
        assertProblem(get("/api/v1/feed"), 401, "/problems/unauthenticated");
        assertThat(feed(a, "?cursor=" + KeysetCursor.ofTsid(post + 1).encode()).get("items")).hasSize(1);
    }

    @Test
    void aPageCostsTheSameQueriesForOneOrFiftyPostsFromFiftyAuthors() {
        TestAccount small = signup();
        TestAccount large = signup();
        long only = insertUser();
        follow(small, only);
        insertPost(only);
        for (int i = 0; i < 50; i++) {
            long author = insertUser();
            follow(large, author);
            insertPost(author);
        }

        long forOne = statements(() -> assertThat(feed(small, "").get("items")).hasSize(1));
        long forFifty = statements(() -> assertThat(feed(large, "?limit=50").get("items")).hasSize(50));

        assertThat(forFifty).isEqualTo(forOne);
    }

    @Test
    void readsAreTimed() {
        TestAccount a = signup();
        double before = feedReads();

        feed(a, "");

        assertThat(feedReads()).isEqualTo(before + 1);
    }

    private double feedReads() {
        // The same tests run with strategy=naive and strategy=timeline; exactly one of the two timers moves.
        double count = 0;
        for (String strategy : List.of("naive", "timeline")) {
            var timer = meters.find("feed.read").tag("strategy", strategy).timer();
            count += timer == null ? 0 : timer.count();
        }
        return count;
    }

    private long statements(Runnable work) {
        long before = sqlStatements.count();
        work.run();
        return sqlStatements.count() - before;
    }

    /** A follow written like FollowService does it, counters included (other tests check them database-wide). */
    private void follow(TestAccount follower, long followee) {
        long followerId = Long.parseLong(follower.id());
        jdbc.update("insert into follows (follower_id, followee_id, created_at) values (?, ?, now())", followerId,
                followee);
        jdbc.update("update users set following_count = following_count + 1 where id = ?", followerId);
        jdbc.update("update users set follower_count = follower_count + 1 where id = ?", followee);
    }

    @Test
    void unpublishedPostsAppearOnlyInTheirAuthorsOwnFeed() {
        TestAccount reader = signup();
        TestAccount author = signup();
        follow(reader, Long.parseLong(author.id()));
        long published = insertPost(Long.parseLong(author.id()));
        long processing = ids.next();
        long failed = ids.next();
        for (long id : List.of(processing, failed)) {
            jdbc.update("insert into posts (id, author_id, caption, created_at, status) values (?, ?, 'p', now(), ?)",
                    id, Long.parseLong(author.id()), id == processing ? "PROCESSING" : "FAILED");
        }

        assertThat(ids(feed(reader, ""))).containsExactly(Long.toString(published));
        assertThat(ids(feed(author, ""))).containsExactly(Long.toString(failed), Long.toString(processing),
                Long.toString(published));
    }

    /** A published post row without media (enough for the feed, much faster than uploading), post_count kept exact. */
    private long insertPost(long authorId) {
        long id = ids.next();
        jdbc.update("insert into posts (id, author_id, caption, created_at) values (?, ?, 'p', now())", id, authorId);
        jdbc.update("update users set post_count = post_count + 1 where id = ?", authorId);
        return id;
    }

    private JsonNode feed(TestAccount reader, String query) {
        HttpResponse<String> response = getAuthenticated("/api/v1/feed" + query, reader.accessToken());
        assertThat(response.statusCode()).isEqualTo(200);
        return json(response);
    }

    private static List<String> ids(JsonNode page) {
        return page.get("items").valueStream().map(item -> item.get("id").asString()).toList();
    }
}
