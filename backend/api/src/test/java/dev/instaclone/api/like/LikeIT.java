package dev.instaclone.api.like;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.test.Http;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

class LikeIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LikeService likes;

    @Test
    void likingAndUnlikingAreIdempotent() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String postId = createPost(ana);

        assertState(like(bob, postId), true, 1);
        assertState(like(bob, postId), true, 1);
        assertState(unlike(bob, postId), false, 0);
        assertState(unlike(bob, postId), false, 0);
        assertThat(likeRows(postId)).isZero();
    }

    @Test
    void nobodyElseCanLikeAPostBeforeItIsPublished() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String postId = createProcessingPost(ana);

        assertProblem(like(bob, postId), 404, "/problems/post-not-found");
        assertProblem(unlike(bob, postId), 404, "/problems/post-not-found");
        assertThat(likeRows(postId)).isZero();
    }

    @Test
    void authorsCanLikeTheirOwnPost() {
        TestAccount ana = signup();
        String postId = createPost(ana);

        assertState(like(ana, postId), true, 1);
        assertThat(read(ana, postId).get("likedByMe").asBoolean()).isTrue();
    }

    @Test
    void readsReflectEachUsersLikeAndTheCount() {
        TestAccount ana = signup();
        TestAccount viewer = signup();
        TestAccount other = signup();
        String postId = createPost(ana);
        for (int i = 0; i < 3; i++) {
            like(signup(), postId);
        }
        assertThat(read(viewer, postId).get("likeCount").asLong()).isEqualTo(3);

        like(viewer, postId);
        JsonNode afterLike = read(viewer, postId);
        assertThat(afterLike.get("likeCount").asLong()).isEqualTo(4);
        assertThat(afterLike.get("likedByMe").asBoolean()).isTrue();
        assertThat(read(other, postId).get("likedByMe").asBoolean()).isFalse();

        unlike(viewer, postId);
        JsonNode afterUnlike = read(viewer, postId);
        assertThat(afterUnlike.get("likeCount").asLong()).isEqualTo(3);
        assertThat(afterUnlike.get("likedByMe").asBoolean()).isFalse();
    }

    @Test
    void unknownAndDeletedPostsAreNotFoundAndDeletingRemovesLikes() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String postId = createPost(ana);
        like(bob, postId);

        HttpResponse<String> deleted = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId)))
                .header("Authorization", "Bearer " + ana.accessToken())
                .DELETE()
                .build());

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertThat(likeRows(postId)).isZero();
        assertProblem(like(bob, postId), 404, "/problems/post-not-found");
        assertProblem(unlike(bob, postId), 404, "/problems/post-not-found");
        assertProblem(like(bob, "1"), 404, "/problems/post-not-found");
        assertProblem(like(bob, "not-a-number"), 404, "/problems/post-not-found");
    }

    @Test
    void anonymousLikesAreRejectedAndChangeNothing() {
        TestAccount ana = signup();
        String postId = createPost(ana);

        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId + "/like")))
                .PUT(HttpRequest.BodyPublishers.noBody())
                .build());

        assertProblem(response, 401, "/problems/unauthenticated");
        assertThat(read(ana, postId).get("likeCount").asLong()).isZero();
    }

    @Test
    void parallelLikesAndUnlikesAreCountedExactly() throws Exception {
        long postId = Long.parseLong(createPost(signup()));
        List<Long> users = IntStream.range(0, 50).mapToObj(i -> insertUser()).toList();

        inParallel(users, user -> likes.like(user, postId));
        assertThat(likeCount(postId)).isEqualTo(50);

        inParallel(users.subList(0, 20), user -> likes.unlike(user, postId));
        assertThat(likeCount(postId)).isEqualTo(30).isEqualTo(likeRows(Long.toString(postId)));
    }

    /** Starts every call at once (one thread each) and waits for all of them; any failure fails the test. */
    private static void inParallel(List<Long> users, java.util.function.LongConsumer call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(users.size())) {
            List<Future<?>> calls = new ArrayList<>();
            for (long user : users) {
                calls.add(pool.submit(() -> {
                    start.await();
                    call.accept(user);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : calls) {
                f.get();
            }
        }
    }

    /** A published post (as the worker leaves it once its image is processed). */
    private String createPost(TestAccount author) {
        String postId = createProcessingPost(author);
        publish(postId);
        return postId;
    }

    private String createProcessingPost(TestAccount author) {
        HttpResponse<String> response = post("/api/v1/posts",
                Map.of("mediaIds", List.of(Long.toString(uploadAndConfirm(author)))),
                "Authorization", "Bearer " + author.accessToken());
        assertThat(response.statusCode()).isEqualTo(201);
        return json(response).get("id").asString();
    }

    private JsonNode read(TestAccount viewer, String postId) {
        return json(getAuthenticated("/api/v1/posts/" + postId, viewer.accessToken()));
    }

    private HttpResponse<String> like(TestAccount user, String postId) {
        return Http.send(likeRequest(user, postId).PUT(HttpRequest.BodyPublishers.noBody()).build());
    }

    private HttpResponse<String> unlike(TestAccount user, String postId) {
        return Http.send(likeRequest(user, postId).DELETE().build());
    }

    private HttpRequest.Builder likeRequest(TestAccount user, String postId) {
        return HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId + "/like")))
                .header("Authorization", "Bearer " + user.accessToken());
    }

    private void assertState(HttpResponse<String> response, boolean liked, long count) {
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("liked").asBoolean()).isEqualTo(liked);
        assertThat(body.get("likeCount").isNumber()).isTrue();
        assertThat(body.get("likeCount").asLong()).isEqualTo(count);
    }

    private long likeCount(long postId) {
        return jdbc.queryForObject("select like_count from posts where id = ?", Long.class, postId);
    }

    private long likeRows(String postId) {
        return jdbc.queryForObject("select count(*) from post_likes where post_id = ?", Long.class, Long.parseLong(postId));
    }
}
