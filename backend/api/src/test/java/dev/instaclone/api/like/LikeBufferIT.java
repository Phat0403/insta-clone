package dev.instaclone.api.like;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.likes.LikeCounterBuffer;
import dev.instaclone.common.test.DockerControl;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedValkey;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** The buffered like path (the worker that applies the buffer does not run here). */
@TestPropertySource(properties = "app.likes.buffered=true")
class LikeBufferIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    LikeCounterBuffer buffer;

    @Autowired
    MeterRegistry meters;

    @Test
    void repeatedLikesAndUnlikesChangeTheBufferOnceAndNeverThePostRow() {
        TestAccount fan = signup();
        long post = insertPost(insertUser(), 0);

        assertThat(json(like(fan, post, "PUT")).get("likeCount").asLong()).isEqualTo(1);
        assertThat(json(like(fan, post, "PUT")).get("likeCount").asLong()).isEqualTo(1);
        assertThat(buffer.pending(post)).isEqualTo(1);
        assertThat(storedCount(post)).isZero();

        assertThat(json(like(fan, post, "DELETE")).get("likeCount").asLong()).isZero();
        assertThat(json(like(fan, post, "DELETE")).get("likeCount").asLong()).isZero();
        assertThat(buffer.pending(post)).isZero();
        assertThat(storedCount(post)).isZero();
    }

    @Test
    void theLikersStateIsImmediateWhileTheStoredCountWaitsForTheFlush() {
        TestAccount fan = signup();
        long post = insertPost(insertUser(), 3);

        like(fan, post, "PUT");
        JsonNode liked = read(fan, post);
        assertThat(liked.get("likedByMe").asBoolean()).isTrue();
        assertThat(liked.get("likeCount").asLong()).isEqualTo(3);

        like(fan, post, "DELETE");
        assertThat(read(fan, post).get("likedByMe").asBoolean()).isFalse();
    }

    @Test
    void withoutTheBufferALikeStillCountsAtOnce() {
        TestAccount fan = signup();
        long post = insertPost(insertUser(), 3);
        double fallbacks = meters.counter("likes.buffer.fallback").count();
        DockerControl.pause(SharedValkey.VALKEY);
        try {
            assertThat(like(fan, post, "PUT").statusCode()).isEqualTo(200);
        } finally {
            DockerControl.unpause(SharedValkey.VALKEY);
        }

        JsonNode read = read(fan, post);
        assertThat(read.get("likedByMe").asBoolean()).isTrue();
        assertThat(read.get("likeCount").asLong()).isEqualTo(4);
        assertThat(meters.counter("likes.buffer.fallback").count() - fallbacks).isEqualTo(1);
    }

    private HttpResponse<String> like(TestAccount account, long postId, String method) {
        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId + "/like")))
                .header("Authorization", "Bearer " + account.accessToken())
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response;
    }

    private JsonNode read(TestAccount viewer, long postId) {
        return json(getAuthenticated("/api/v1/posts/" + postId, viewer.accessToken()));
    }

    private long storedCount(long postId) {
        return jdbc.queryForObject("select like_count from posts where id = ?", Long.class, postId);
    }

    /** A published post whose stored count matches {@code likes} real like rows. */
    private long insertPost(long authorId, int likes) {
        long id = ids.next();
        jdbc.update("insert into posts (id, author_id, caption, created_at) values (?, ?, 'p', now())", id, authorId);
        jdbc.update("update users set post_count = post_count + 1 where id = ?", authorId);
        for (int i = 0; i < likes; i++) {
            jdbc.update("insert into post_likes (post_id, user_id, created_at) values (?, ?, now())", id, insertUser());
        }
        jdbc.update("update posts set like_count = ? where id = ?", likes, id);
        return id;
    }
}
