package dev.instaclone.api.post;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.api.SqlStatementCounter;
import dev.instaclone.common.test.Http;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

@Import(SqlStatementCounter.Config.class)
class PostIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PostHydrator hydrator;

    @Autowired
    SqlStatementCounter sqlStatements;

    @Test
    void createsACarouselPostInTheGivenOrder() {
        TestAccount ana = signup();
        long a = uploadAndConfirm(ana);
        long b = uploadAndConfirm(ana);
        long c = uploadAndConfirm(ana);

        HttpResponse<String> response = create(ana, List.of(b, a, c), "Sunset");

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode post = json(response);
        assertThat(post.get("id").isString()).isTrue();
        assertThat(post.get("caption").asString()).isEqualTo("Sunset");
        assertThat(post.get("media").valueStream().map(m -> m.get("id").asString()))
                .containsExactly(Long.toString(b), Long.toString(a), Long.toString(c));
        assertThat(post.get("media").get(0).get("url").asString()).endsWith("/originals/" + b);
        assertThat(post.get("author").get("username").asString()).isEqualTo(ana.username());
        assertThat(postCount(ana)).isEqualTo(1);
    }

    @Test
    void captionIsOptionalAndStoredVerbatim() {
        TestAccount ana = signup();

        JsonNode noCaption = json(create(ana, List.of(uploadAndConfirm(ana)), null));
        JsonNode spaced = json(create(ana, List.of(uploadAndConfirm(ana)), "  two  spaces \n<b>not html</b>  "));

        assertThat(noCaption.get("caption").asString()).isEmpty();
        assertThat(spaced.get("caption").asString()).isEqualTo("  two  spaces \n<b>not html</b>  ");
        assertThat(postCount(ana)).isEqualTo(2);
    }

    @Test
    void rejectsBadShapesWithoutCreatingAPost() {
        TestAccount ana = signup();
        long a = uploadAndConfirm(ana);

        assertProblem(create(ana, List.of(), "x"), 400, "/problems/validation");
        assertProblem(create(ana, List.of(a, a), "x"), 400, "/problems/validation");
        assertProblem(create(ana, List.of(a), "x".repeat(2_201)), 400, "/problems/validation");
        assertThat(postCount(ana)).isZero();
        assertThat(attached(a)).isFalse();
    }

    @Test
    void pendingMediaFailsTheWholePostAndAttachesNothing() {
        TestAccount ana = signup();
        long uploaded = uploadAndConfirm(ana);
        long pending = Long.parseLong(json(post("/api/v1/media/upload-urls", Map.of("contentType", "image/png", "sizeBytes", 5),
                "Authorization", "Bearer " + ana.accessToken())).get("mediaId").asString());

        assertProblem(create(ana, List.of(uploaded, pending), "x"), 409, "/problems/media-not-uploaded");

        assertNothingCreated(ana, uploaded);
    }

    @Test
    void anotherUsersMediaIsNotFound() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        long mine = uploadAndConfirm(ana);
        long bobs = uploadAndConfirm(bob);

        assertProblem(create(ana, List.of(mine, bobs), "x"), 404, "/problems/media-not-found");

        assertNothingCreated(ana, mine);
        assertThat(attached(bobs)).isFalse();
    }

    @Test
    void mediaAlreadyInAPostCannotBeReused() {
        TestAccount ana = signup();
        long used = uploadAndConfirm(ana);
        long fresh = uploadAndConfirm(ana);
        create(ana, List.of(used), "first");

        assertProblem(create(ana, List.of(fresh, used), "second"), 409, "/problems/media-in-use");

        assertThat(postCount(ana)).isEqualTo(1);
        assertThat(attached(fresh)).isFalse();
    }

    @Test
    void anyoneSignedInCanReadAPost() {
        TestAccount ana = signup();
        String postId = json(create(ana, List.of(uploadAndConfirm(ana)), "hi")).get("id").asString();

        HttpResponse<String> response = getAuthenticated("/api/v1/posts/" + postId, signup().accessToken());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("caption").asString()).isEqualTo("hi");
        assertThat(json(response).get("createdAt").asString()).isNotBlank();
        assertProblem(getAuthenticated("/api/v1/posts/1", ana.accessToken()), 404, "/problems/post-not-found");
        assertProblem(getAuthenticated("/api/v1/posts/abc", ana.accessToken()), 404, "/problems/post-not-found");
        assertProblem(get("/api/v1/posts/" + postId), 401, "/problems/unauthenticated");
        assertProblem(get("/api/v1/users/" + ana.username() + "/posts"), 401, "/problems/unauthenticated");
    }

    @Test
    void authorDeletesAPost() {
        TestAccount ana = signup();
        long a = uploadAndConfirm(ana);
        long b = uploadAndConfirm(ana);
        String postId = json(create(ana, List.of(a, b), "bye")).get("id").asString();

        HttpResponse<String> deleted = delete(ana, postId);

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertProblem(getAuthenticated("/api/v1/posts/" + postId, ana.accessToken()), 404, "/problems/post-not-found");
        assertThat(grid(ana, "").get("items")).isEmpty();
        assertThat(postCount(ana)).isZero();
        for (long media : List.of(a, b)) {
            assertThat(jdbc.queryForMap("select attached_at is null as free, detached_at is not null as released from media where id = ?", media))
                    .containsEntry("free", true).containsEntry("released", true);
        }
        assertProblem(delete(ana, postId), 404, "/problems/post-not-found");
    }

    @Test
    void onlyTheAuthorCanDelete() {
        TestAccount ana = signup();
        String postId = json(create(ana, List.of(uploadAndConfirm(ana)), "mine")).get("id").asString();

        assertProblem(delete(signup(), postId), 403, "/problems/not-post-author");
        assertThat(getAuthenticated("/api/v1/posts/" + postId, ana.accessToken()).statusCode()).isEqualTo(200);
        assertThat(postCount(ana)).isEqualTo(1);
    }

    @Test
    void gridPagesNewestFirstWithoutGapsOrDuplicates() {
        TestAccount ana = signup();
        List<String> newestFirst = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            List<Long> media = i % 5 == 0 ? List.of(uploadAndConfirm(ana), uploadAndConfirm(ana)) : List.of(uploadAndConfirm(ana));
            newestFirst.addFirst(json(create(ana, media, "post " + i)).get("id").asString());
        }

        JsonNode page1 = grid(ana, "");
        JsonNode page2 = grid(ana, "?cursor=" + page1.get("nextCursor").asString());

        assertThat(ids(page1)).containsExactlyElementsOf(newestFirst.subList(0, 20));
        assertThat(ids(page2)).containsExactlyElementsOf(newestFirst.subList(20, 25));
        assertThat(page2.get("nextCursor").isNull()).isTrue();
        assertThat(page1.get("items").get(0).get("thumbnailUrl").asString()).contains("/originals/");
        assertThat(page2.get("items").get(4).get("mediaCount").asInt()).isEqualTo(2);
    }

    @Test
    void aNewPostIsFirstInTheGridOnTheNextRequest() {
        TestAccount ana = signup();
        create(ana, List.of(uploadAndConfirm(ana)), "older");

        String newest = json(create(ana, List.of(uploadAndConfirm(ana)), "newer")).get("id").asString();

        assertThat(ids(grid(ana, "")).getFirst()).isEqualTo(newest);
    }

    @Test
    void gridRejectsBadInputAndHandlesUsersWithoutPosts() {
        TestAccount ana = signup();

        JsonNode empty = grid(ana, "");
        assertThat(empty.get("items")).isEmpty();
        assertThat(empty.get("nextCursor").isNull()).isTrue();
        assertProblem(getAuthenticated("/api/v1/users/" + ana.username() + "/posts?limit=100", ana.accessToken()), 400,
                "/problems/invalid-page-size");
        assertProblem(getAuthenticated("/api/v1/users/" + ana.username() + "/posts?cursor=forged", ana.accessToken()), 400,
                "/problems/invalid-cursor");
        assertProblem(getAuthenticated("/api/v1/users/nobody_" + uniqueUsername() + "/posts", ana.accessToken()), 404,
                "/problems/user-not-found");
    }

    @Test
    void hydratingTwentyPostsCostsTheSameQueriesAsOne() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        for (int i = 0; i < 10; i++) {
            create(ana, List.of(uploadAndConfirm(ana), uploadAndConfirm(ana)), "a" + i);
            create(bob, List.of(uploadAndConfirm(bob)), "b" + i);
        }
        List<PostHydrator.PostRow> rows = jdbc.query(
                "select " + PostHydrator.COLUMNS + " from posts where author_id in (?, ?) order by id desc",
                (rs, i) -> PostHydrator.row(rs), Long.parseLong(ana.id()), Long.parseLong(bob.id()));
        long viewer = Long.parseLong(bob.id());

        long one = statements(() -> hydrator.hydrate(rows.subList(0, 1), viewer));
        long twenty = statements(() -> assertThat(hydrator.hydrate(rows, viewer)).hasSize(20));

        // Authors, media, and the viewer's likes.
        assertThat(twenty).isEqualTo(one).isEqualTo(3);
    }

    private long statements(Runnable work) {
        long before = sqlStatements.count();
        work.run();
        return sqlStatements.count() - before;
    }

    private void assertNothingCreated(TestAccount account, long media) {
        assertThat(postCount(account)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from posts where author_id = ?", Integer.class,
                Long.parseLong(account.id()))).isZero();
        assertThat(attached(media)).isFalse();
    }

    private boolean attached(long mediaId) {
        return jdbc.queryForObject("select attached_at is not null from media where id = ?", Boolean.class, mediaId);
    }

    private int postCount(TestAccount account) {
        return json(getAuthenticated("/api/v1/users/" + account.username(), account.accessToken())).get("postCount").asInt();
    }

    private JsonNode grid(TestAccount account, String query) {
        return json(getAuthenticated("/api/v1/users/" + account.username() + "/posts" + query, account.accessToken()));
    }

    private HttpResponse<String> create(TestAccount account, List<Long> mediaIds, String caption) {
        Map<String, Object> body = new HashMap<>();
        body.put("mediaIds", mediaIds.stream().map(String::valueOf).toList());
        body.put("caption", caption);
        return post("/api/v1/posts", body, "Authorization", "Bearer " + account.accessToken());
    }

    private HttpResponse<String> delete(TestAccount account, String postId) {
        return Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId)))
                .header("Authorization", "Bearer " + account.accessToken())
                .DELETE()
                .build());
    }

    private static List<String> ids(JsonNode page) {
        return page.get("items").valueStream().map(item -> item.get("id").asString()).toList();
    }
}
