package dev.instaclone.api.post;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.api.SqlStatementCounter;
import dev.instaclone.common.media.PostPublisher;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Import(SqlStatementCounter.Config.class)
class PostIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PostHydrator hydrator;

    @Autowired
    SqlStatementCounter sqlStatements;

    @Autowired
    PostPublisher publisher;

    @Autowired
    TransactionTemplate transactions;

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
        assertThat(post.get("author").get("username").asString()).isEqualTo(ana.username());
        // Processed in the background: private originals have no URL, and others cannot see it yet.
        assertThat(post.get("status").asString()).isEqualTo("PROCESSING");
        assertThat(post.get("media").get(0).get("url").isNull()).isTrue();
        assertThat(post.get("media").get(0).get("variants")).isEmpty();
        assertThat(processingJobs(post.get("id").asString())).isEqualTo(1);
        assertThat(postCount(ana)).as("counts published posts").isZero();
    }

    @Test
    void aProcessingOrFailedPostIsTheAuthorsAlone() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String processing = json(create(ana, List.of(uploadAndConfirm(ana)), "soon")).get("id").asString();
        String failed = json(create(ana, List.of(uploadAndConfirm(ana)), "broken")).get("id").asString();
        transactions.executeWithoutResult(status -> publisher.fail(Long.parseLong(failed), "This image could not be read."));

        assertThat(json(getAuthenticated("/api/v1/posts/" + processing, ana.accessToken())).get("status").asString())
                .isEqualTo("PROCESSING");
        JsonNode failedForAuthor = json(getAuthenticated("/api/v1/posts/" + failed, ana.accessToken()));
        assertThat(failedForAuthor.get("status").asString()).isEqualTo("FAILED");
        assertThat(failedForAuthor.get("failureReason").asString()).isEqualTo("This image could not be read.");
        assertThat(grid(ana, "").get("items").valueStream().map(item -> item.get("status").asString()))
                .containsExactly("FAILED", "PROCESSING");
        for (String postId : List.of(processing, failed)) {
            assertProblem(getAuthenticated("/api/v1/posts/" + postId, bob.accessToken()), 404, "/problems/post-not-found");
        }
        assertThat(gridAs(bob, ana, "").get("items")).isEmpty();

        publish(processing);

        assertThat(json(getAuthenticated("/api/v1/posts/" + processing, bob.accessToken())).get("status").asString())
                .isEqualTo("PUBLISHED");
        assertThat(ids(gridAs(bob, ana, ""))).containsExactly(processing);
        assertThat(postCount(ana)).isEqualTo(1);
    }

    @Test
    void processedImagesAreServedFromTheirVariants() {
        TestAccount ana = signup();
        long media = uploadAndConfirm(ana);
        String postId = json(create(ana, List.of(media), "done")).get("id").asString();
        // What the worker records for a 4000 x 3000 photo.
        jdbc.update("""
                update media set processing_state = 'PROCESSED', content_sha256 = decode('ab', 'hex'), width = 4000,
                       height = 3000, blurhash = 'LKO2?U%2Tw=w]~RBVZRi};RPxuwH', variants = cast(? as jsonb)
                where id = ?""", """
                [{"name":"master","width":1440,"height":1080,"key":"m/ab/v1/master.webp"},
                 {"name":"w1080","width":1080,"height":810,"key":"m/ab/v1/w1080.webp"},
                 {"name":"w640","width":640,"height":480,"key":"m/ab/v1/w640.webp"},
                 {"name":"w320","width":320,"height":240,"key":"m/ab/v1/w320.webp"}]""", media);
        publish(postId);

        JsonNode image = json(getAuthenticated("/api/v1/posts/" + postId, signup().accessToken())).get("media").get(0);

        assertThat(image.get("url").asString()).endsWith("/m/ab/v1/master.webp");
        assertThat(image.get("width").asInt()).isEqualTo(4000);
        assertThat(image.get("height").asInt()).isEqualTo(3000);
        assertThat(image.get("blurhash").asString()).isEqualTo("LKO2?U%2Tw=w]~RBVZRi};RPxuwH");
        assertThat(image.get("variants").valueStream().map(v -> v.get("width").asInt())).containsExactly(320, 640, 1080, 1440);
        assertThat(image.get("variants").get(0).get("url").asString()).endsWith("/m/ab/v1/w320.webp");
        JsonNode tile = grid(ana, "").get("items").get(0);
        assertThat(tile.get("thumbnailUrl").asString()).endsWith("/m/ab/v1/w640.webp");
        assertThat(tile.get("blurhash").asString()).isEqualTo("LKO2?U%2Tw=w]~RBVZRi};RPxuwH");
    }

    @Test
    void captionIsOptionalAndStoredVerbatim() {
        TestAccount ana = signup();

        JsonNode noCaption = json(create(ana, List.of(uploadAndConfirm(ana)), null));
        JsonNode spaced = json(create(ana, List.of(uploadAndConfirm(ana)), "  two  spaces \n<b>not html</b>  "));

        assertThat(noCaption.get("caption").asString()).isEmpty();
        assertThat(spaced.get("caption").asString()).isEqualTo("  two  spaces \n<b>not html</b>  ");
    }

    @Test
    void rejectsBadShapesWithoutCreatingAPost() {
        TestAccount ana = signup();
        long a = uploadAndConfirm(ana);

        assertProblem(create(ana, List.of(), "x"), 400, "/problems/validation");
        assertProblem(create(ana, List.of(a, a), "x"), 400, "/problems/validation");
        assertProblem(create(ana, List.of(a), "x".repeat(2_201)), 400, "/problems/validation");
        assertThat(postRows(ana)).isZero();
        assertThat(attached(a)).isFalse();
    }

    @Test
    void pendingMediaFailsTheWholePostAndAttachesNothing() {
        TestAccount ana = signup();
        long uploaded = uploadAndConfirm(ana);
        long pending = Long.parseLong(json(post("/api/v1/media/upload-urls", Map.of("contentType", "image/png", "sizeBytes", 5),
                "Authorization", "Bearer " + ana.accessToken())).get("mediaId").asString());
        long jobsBefore = allProcessingJobs();

        assertProblem(create(ana, List.of(uploaded, pending), "x"), 409, "/problems/media-not-uploaded");

        assertNothingCreated(ana, uploaded);
        assertThat(allProcessingJobs()).as("no processing scheduled for a failed create").isEqualTo(jobsBefore);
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

        assertThat(postRows(ana)).isEqualTo(1);
        assertThat(attached(fresh)).isFalse();
    }

    @Test
    void anyoneSignedInCanReadAPublishedPost() {
        TestAccount ana = signup();
        String postId = json(create(ana, List.of(uploadAndConfirm(ana)), "hi")).get("id").asString();
        publish(postId);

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
        publish(postId);
        assertThat(postCount(ana)).isEqualTo(1);

        HttpResponse<String> deleted = delete(ana, postId);

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertProblem(getAuthenticated("/api/v1/posts/" + postId, ana.accessToken()), 404, "/problems/post-not-found");
        assertThat(grid(ana, "").get("items")).isEmpty();
        assertThat(postCount(ana)).isZero();
        // An image belongs to one post: its rows go now, and a job deletes the stored objects.
        assertThat(jdbc.queryForObject("select count(*) from media where id in (?, ?)", Integer.class, a, b)).isZero();
        assertThat(jdbc.queryForList("""
                select jsonb_path_query(payload, '$.originals[*].key') #>> '{}' from jobs
                where type = 'media.cleanup' and payload @> cast(? as jsonb)""", String.class,
                "{\"originals\": [{\"location\": \"uploads\", \"key\": \"originals/" + a + "\"}]}"))
                .containsExactlyInAnyOrder("originals/" + a, "originals/" + b);
        assertProblem(delete(ana, postId), 404, "/problems/post-not-found");
    }

    @Test
    void deletingAPostThatIsStillProcessingLeavesTheCountAlone() {
        TestAccount ana = signup();
        String published = json(create(ana, List.of(uploadAndConfirm(ana)), "kept")).get("id").asString();
        publish(published);
        String processing = json(create(ana, List.of(uploadAndConfirm(ana)), "gone")).get("id").asString();

        assertThat(delete(ana, processing).statusCode()).isEqualTo(204);

        assertThat(postCount(ana)).isEqualTo(1);
        assertThat(ids(grid(ana, ""))).containsExactly(published);
    }

    @Test
    void onlyTheAuthorCanDelete() {
        TestAccount ana = signup();
        String postId = json(create(ana, List.of(uploadAndConfirm(ana)), "mine")).get("id").asString();
        publish(postId);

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
        assertThat(page1.get("items").get(0).get("thumbnailUrl").isNull()).as("not processed yet").isTrue();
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
        assertThat(postRows(account)).isZero();
        assertThat(attached(media)).isFalse();
    }

    private int postRows(TestAccount account) {
        return jdbc.queryForObject("select count(*) from posts where author_id = ?", Integer.class,
                Long.parseLong(account.id()));
    }

    private long processingJobs(String postId) {
        return jdbc.queryForObject("select count(*) from jobs where type = 'post.process-media' and state = 'PENDING' "
                + "and (payload ->> 'postId')::bigint = ?", Long.class, Long.parseLong(postId));
    }

    private long allProcessingJobs() {
        return jdbc.queryForObject("select count(*) from jobs where type = 'post.process-media'", Long.class);
    }

    private boolean attached(long mediaId) {
        return jdbc.queryForObject("select attached_at is not null from media where id = ?", Boolean.class, mediaId);
    }

    private int postCount(TestAccount account) {
        return json(getAuthenticated("/api/v1/users/" + account.username(), account.accessToken())).get("postCount").asInt();
    }

    private JsonNode grid(TestAccount account, String query) {
        return gridAs(account, account, query);
    }

    private JsonNode gridAs(TestAccount viewer, TestAccount owner, String query) {
        return json(getAuthenticated("/api/v1/users/" + owner.username() + "/posts" + query, viewer.accessToken()));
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
