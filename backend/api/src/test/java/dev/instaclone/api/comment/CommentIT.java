package dev.instaclone.api.comment;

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
class CommentIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SqlStatementCounter sqlStatements;

    @Test
    void addsATrimmedComment() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String postId = createPost(ana);

        HttpResponse<String> response = comment(bob, postId, "  Nice shot!  ");

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = json(response);
        assertThat(body.get("text").asString()).isEqualTo("Nice shot!");
        assertThat(body.get("postId").asString()).isEqualTo(postId);
        assertThat(body.get("author").get("username").asString()).isEqualTo(bob.username());
        assertThat(body.get("id").isString()).isTrue();
        assertThat(body.get("createdAt").asString()).isNotBlank();
    }

    @Test
    void nobodyElseCanCommentOnOrReadCommentsOfAPostBeforeItIsPublished() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String postId = createProcessingPost(ana);

        assertProblem(comment(bob, postId, "first!"), 404, "/problems/post-not-found");
        assertProblem(getAuthenticated("/api/v1/posts/" + postId + "/comments", bob.accessToken()), 404,
                "/problems/post-not-found");
        assertThat(comment(ana, postId, "note to self").statusCode()).as("the author still can").isEqualTo(201);
        assertThat(jdbc.queryForObject("select count(*) from comments where post_id = ?", Long.class,
                Long.parseLong(postId))).isEqualTo(1);
    }

    @Test
    void rejectsBlankAndTooLongCommentsAndMissingPosts() {
        TestAccount ana = signup();
        String postId = createPost(ana);
        String emoji = "\uD83D\uDE00";

        assertProblem(comment(ana, postId, "     "), 400, "/problems/validation");
        assertProblem(comment(ana, postId, null), 400, "/problems/validation");
        assertProblem(comment(ana, postId, " " + "a".repeat(501) + " "), 400, "/problems/validation");
        assertThat(comment(ana, postId, " " + emoji.repeat(500) + " ").statusCode()).isEqualTo(201);
        assertThat(commentCount(ana, postId)).isEqualTo(1);
        assertProblem(comment(ana, "1", "hi"), 404, "/problems/post-not-found");
        HttpResponse<String> anonymous = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId + "/comments")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"hi\"}"))
                .build());
        assertProblem(anonymous, 401, "/problems/unauthenticated");
        assertProblem(get("/api/v1/posts/" + postId + "/comments"), 401, "/problems/unauthenticated");
    }

    @Test
    void markupIsStoredAndReturnedAsIs() {
        TestAccount ana = signup();
        String postId = createPost(ana);
        comment(ana, postId, "<b>hi</b>");

        assertThat(list(ana, postId, "").get("items").get(0).get("text").asString()).isEqualTo("<b>hi</b>");
    }

    @Test
    void listsNewestFirstAcrossPagesWithoutGapsOrDuplicates() {
        TestAccount ana = signup();
        String postId = createPost(ana);
        List<String> newestFirst = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            newestFirst.addFirst(json(comment(ana, postId, "comment " + i)).get("id").asString());
        }

        JsonNode page1 = list(ana, postId, "");
        JsonNode page2 = list(ana, postId, "?cursor=" + page1.get("nextCursor").asString());

        assertThat(ids(page1)).containsExactlyElementsOf(newestFirst.subList(0, 20));
        assertThat(ids(page2)).containsExactlyElementsOf(newestFirst.subList(20, 30));
        assertThat(page2.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void listingHandlesEmptyPostsBadCursorsAndMissingPosts() {
        TestAccount ana = signup();
        String postId = createPost(ana);

        JsonNode empty = list(ana, postId, "");
        assertThat(empty.get("items")).isEmpty();
        assertThat(empty.get("nextCursor").isNull()).isTrue();
        assertProblem(getAuthenticated("/api/v1/posts/" + postId + "/comments?cursor=nope", ana.accessToken()), 400,
                "/problems/invalid-cursor");
        assertProblem(getAuthenticated("/api/v1/posts/" + postId + "/comments?limit=51", ana.accessToken()), 400,
                "/problems/invalid-page-size");
        assertProblem(getAuthenticated("/api/v1/posts/1/comments", ana.accessToken()), 404, "/problems/post-not-found");
    }

    @Test
    void listingCostsTheSameQueriesForOneOrTwentyComments() {
        TestAccount ana = signup();
        String one = createPost(ana);
        String twenty = createPost(ana);
        comment(ana, one, "only");
        for (int i = 0; i < 20; i++) {
            comment(i % 2 == 0 ? ana : signup(), twenty, "c" + i);
        }

        long forOne = statements(() -> list(ana, one, ""));
        long forTwenty = statements(() -> assertThat(list(ana, twenty, "").get("items")).hasSize(20));

        assertThat(forTwenty).isEqualTo(forOne);
    }

    @Test
    void theCommentAuthorAndThePostAuthorMayDeleteNobodyElse() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        TestAccount eve = signup();
        String postId = createPost(ana);
        String bobsFirst = json(comment(bob, postId, "first")).get("id").asString();
        String bobsSecond = json(comment(bob, postId, "second")).get("id").asString();

        assertProblem(delete(eve, bobsFirst), 403, "/problems/cannot-delete-comment");
        assertThat(ids(list(eve, postId, ""))).contains(bobsFirst);

        assertThat(delete(bob, bobsFirst).statusCode()).isEqualTo(204);
        assertThat(delete(ana, bobsSecond).statusCode()).isEqualTo(204);
        assertThat(list(ana, postId, "").get("items")).isEmpty();
        assertProblem(delete(bob, bobsFirst), 404, "/problems/comment-not-found");
        assertProblem(delete(bob, "x"), 404, "/problems/comment-not-found");
        assertThat(commentCount(ana, postId)).isZero();
    }

    @Test
    void theCountFollowsAddsAndDeletes() {
        TestAccount ana = signup();
        String postId = createPost(ana);
        comment(ana, postId, "one");
        String second = json(comment(ana, postId, "two")).get("id").asString();
        assertThat(commentCount(ana, postId)).isEqualTo(2);

        comment(ana, postId, "three");
        assertThat(commentCount(ana, postId)).isEqualTo(3);
        delete(ana, second);
        assertThat(commentCount(ana, postId)).isEqualTo(2);
    }

    @Test
    void deletingThePostDeletesItsComments() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String postId = createPost(ana);
        String commentId = json(comment(bob, postId, "bye")).get("id").asString();

        HttpResponse<String> deleted = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId)))
                .header("Authorization", "Bearer " + ana.accessToken())
                .DELETE()
                .build());

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertProblem(getAuthenticated("/api/v1/posts/" + postId + "/comments", bob.accessToken()), 404,
                "/problems/post-not-found");
        assertProblem(delete(bob, commentId), 404, "/problems/comment-not-found");
        assertThat(jdbc.queryForObject("select count(*) from comments where post_id = ?", Integer.class,
                Long.parseLong(postId))).isZero();
    }

    private long statements(Runnable work) {
        long before = sqlStatements.count();
        work.run();
        return sqlStatements.count() - before;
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

    private HttpResponse<String> comment(TestAccount author, String postId, String text) {
        Map<String, Object> body = new HashMap<>();
        body.put("text", text);
        return post("/api/v1/posts/" + postId + "/comments", body, "Authorization", "Bearer " + author.accessToken());
    }

    private JsonNode list(TestAccount viewer, String postId, String query) {
        return json(getAuthenticated("/api/v1/posts/" + postId + "/comments" + query, viewer.accessToken()));
    }

    private HttpResponse<String> delete(TestAccount user, String commentId) {
        return Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/comments/" + commentId)))
                .header("Authorization", "Bearer " + user.accessToken())
                .DELETE()
                .build());
    }

    private long commentCount(TestAccount viewer, String postId) {
        return json(getAuthenticated("/api/v1/posts/" + postId, viewer.accessToken())).get("commentCount").asLong();
    }

    private static List<String> ids(JsonNode page) {
        return page.get("items").valueStream().map(item -> item.get("id").asString()).toList();
    }
}
