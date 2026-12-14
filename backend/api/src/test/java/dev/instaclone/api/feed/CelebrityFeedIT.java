package dev.instaclone.api.feed;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.feed.AuthorPostsStore;
import dev.instaclone.common.feed.TimelineStore;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.test.Http;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Feeds merged with pull authors' recent posts. No worker runs here, so fan-out is simulated:
 * regular authors' posts go into the reader's timeline, pull authors' posts into their
 * recent-posts set when it exists (as the worker does); missing sets are rebuilt on read.
 */
class CelebrityFeedIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    TimelineStore timelines;

    @Autowired
    AuthorPostsStore authorPosts;

    @Autowired
    NaiveFeed naive;

    @Autowired
    MeterRegistry meters;

    @Autowired
    PullAuthors pullAuthors;

    @Test
    void followingAPullAuthorShowsTheirPostsOnTheNextReadAndUnfollowingHidesThem() {
        TestAccount reader = signup();
        TestAccount celebrity = signup();
        long celebrityId = Long.parseLong(celebrity.id());
        makePullAuthor(celebrityId);
        assertThat(ids(feed(reader, ""))).isEmpty();
        List<String> posts = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            posts.addFirst(Long.toString(insertPost(celebrityId)));
        }

        assertThat(followRequest(reader, celebrity, "PUT")).isEqualTo(200);
        assertThat(ids(feed(reader, ""))).containsExactlyElementsOf(posts);

        assertThat(followRequest(reader, celebrity, "DELETE")).isEqualTo(200);
        assertThat(ids(feed(reader, ""))).isEmpty();
    }

    @Test
    void aPullAuthorsRecentPostsAreRebuiltFromPostgresAfterTheCacheIsLost() {
        TestAccount reader = signup();
        long celebrity = insertUser();
        makePullAuthor(celebrity);
        follow(reader, celebrity);
        List<Long> newestFirst = new ArrayList<>();
        for (int i = 0; i < 310; i++) {
            newestFirst.addFirst(insertPost(celebrity));
        }

        feed(reader, "");
        List<Long> cached = authorPostIds(celebrity);
        assertThat(cached).containsExactlyElementsOf(newestFirst.subList(0, TimelineStore.CAP));
        assertThat(authorPosts.isComplete(celebrity)).isFalse();

        authorPosts.delete(celebrity);
        feed(reader, "");
        assertThat(authorPostIds(celebrity)).containsExactlyElementsOf(cached);
    }

    @Test
    void pagingAMergedFeedReturnsTheNaiveFeedExactlyOnceAtEveryPageSize() {
        TestAccount reader = signup();
        long readerId = Long.parseLong(reader.id());
        List<Long> regular = List.of(insertUser(), insertUser());
        List<Long> pull = List.of(insertUser(), insertUser());
        regular.forEach(author -> follow(reader, author));
        pull.forEach(author -> {
            makePullAuthor(author);
            follow(reader, author);
        });
        feed(reader, "");
        for (int i = 0; i < 60; i++) {
            long author = (i % 4 < 2 ? regular : pull).get(i % 2);
            long post = insertPost(author);
            if (regular.contains(author)) {
                timelines.insertIfExists(readerId, post);
            } else {
                authorPosts.insertIfExists(author, post);
            }
            if (i % 9 == 0) {
                // Fan-out also delivers into the author's own timeline.
                timelines.insertIfExists(readerId, insertPost(readerId));
            }
        }
        List<String> expected = naiveIds(readerId);
        assertThat(expected).hasSize(67);
        double merges = timerCount("feed.merge");

        for (int size : new int[] {1, 20, 50}) {
            assertThat(allPages(reader, size)).as("page size %d", size).containsExactlyElementsOf(expected);
        }
        assertThat(timerCount("feed.merge")).isGreaterThan(merges);
    }

    @Test
    void aPullAuthorPublishingBetweenPagesIsNotInsertedIntoLaterPages() {
        TestAccount reader = signup();
        long celebrity = insertUser();
        long regular = insertUser();
        makePullAuthor(celebrity);
        follow(reader, celebrity);
        follow(reader, regular);
        feed(reader, "");
        for (int i = 0; i < 30; i++) {
            long post = insertPost(i % 2 == 0 ? celebrity : regular);
            if (i % 2 == 1) {
                timelines.insertIfExists(Long.parseLong(reader.id()), post);
            } else {
                authorPosts.insertIfExists(celebrity, post);
            }
        }
        List<String> before = naiveIds(Long.parseLong(reader.id()));

        JsonNode page1 = feed(reader, "");
        assertThat(page1.get("nextCursor").isNull()).isFalse();
        long late = insertPost(celebrity);
        authorPosts.insertIfExists(celebrity, late);
        List<String> seen = new ArrayList<>(ids(page1));
        String cursor = page1.get("nextCursor").asString();
        while (cursor != null) {
            JsonNode page = feed(reader, "?cursor=" + cursor);
            seen.addAll(ids(page));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        }

        assertThat(seen).containsExactlyElementsOf(before).doesNotContain(Long.toString(late));
        assertThat(ids(feed(reader, "")).getFirst()).isEqualTo(Long.toString(late));
    }

    @Test
    void aReaderFollowingMoreThanAHundredPullAuthorsGetsTheSameFeed() {
        TestAccount reader = signup();
        long readerId = Long.parseLong(reader.id());
        // The timeline holds one older post, so the newer pull posts come from the merge, not the fallback.
        timelines.createSentinel(readerId);
        long regular = insertUser();
        follow(reader, regular);
        timelines.insertIfExists(readerId, insertPost(regular));
        for (int i = 0; i < TimelineFeed.MAX_CACHED_PULL_AUTHORS + 20; i++) {
            long author = insertUser();
            makePullAuthor(author);
            follow(reader, author);
            insertPost(author);
        }
        List<String> expected = naiveIds(readerId);
        double deepPages = timerCount("feed.deep_page");

        assertThat(ids(feed(reader, "?limit=50"))).containsExactlyElementsOf(expected.subList(0, 50));
        assertThat(timerCount("feed.deep_page")).isEqualTo(deepPages);
        assertThat(allPages(reader, 50)).containsExactlyElementsOf(expected);
    }

    @Test
    void anAuthorPromotedAfterTheirPostsWerePushedAppearsExactlyOnce() {
        TestAccount reader = signup();
        long readerId = Long.parseLong(reader.id());
        long author = insertUser();
        follow(reader, author);
        List<String> newestFirst = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            newestFirst.addFirst(Long.toString(insertPost(author)));
        }
        assertThat(ids(feed(reader, ""))).containsExactlyElementsOf(newestFirst);

        makePullAuthor(author);
        // Reclassification reaches cached pull sets within 60 s; here the cache is dropped directly.
        pullAuthors.forget(readerId);
        for (int i = 0; i < 2; i++) {
            newestFirst.addFirst(Long.toString(insertPost(author)));
        }

        assertThat(ids(feed(reader, ""))).containsExactlyElementsOf(newestFirst);
    }

    private List<String> allPages(TestAccount reader, int size) {
        List<String> seen = new ArrayList<>();
        String query = "?limit=" + size;
        for (int guard = 0; guard < 500; guard++) {
            JsonNode page = feed(reader, query);
            seen.addAll(ids(page));
            if (page.get("nextCursor").isNull()) {
                return seen;
            }
            query = "?limit=" + size + "&cursor=" + page.get("nextCursor").asString();
        }
        throw new AssertionError("paging did not end");
    }

    private List<String> naiveIds(long readerId) {
        return naive.rows(readerId, null, 1000, false).stream().map(row -> Long.toString(row.id())).toList();
    }

    private List<Long> authorPostIds(long author) {
        return authorPosts.slice(author, null, TimelineStore.CAP).stream().map(TimelineStore.Entry::postId).toList();
    }

    private double timerCount(String name) {
        var timer = meters.find(name).timer();
        return timer == null ? 0 : timer.count();
    }

    private void makePullAuthor(long userId) {
        jdbc.update("update users set pull_author = true where id = ?", userId);
    }

    private int followRequest(TestAccount follower, TestAccount followee, String method) {
        return Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/users/" + followee.username() + "/follow")))
                .header("Authorization", "Bearer " + follower.accessToken())
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build()).statusCode();
    }

    /** A follow written like FollowService does it, counters included. */
    private void follow(TestAccount follower, long followee) {
        long followerId = Long.parseLong(follower.id());
        jdbc.update("insert into follows (follower_id, followee_id, created_at) values (?, ?, now())", followerId,
                followee);
        jdbc.update("update users set following_count = following_count + 1 where id = ?", followerId);
        jdbc.update("update users set follower_count = follower_count + 1 where id = ?", followee);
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
