package dev.instaclone.api.follow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.api.SqlStatementCounter;
import dev.instaclone.common.test.Http;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

@Import(SqlStatementCounter.Config.class)
class FollowIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SqlStatementCounter sqlStatements;

    @Test
    void firstFollowAddsOneFollower() {
        TestAccount ana = signup();
        TestAccount bob = signup();

        HttpResponse<String> response = follow(bob, ana);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("following").asBoolean()).isTrue();
        assertThat(json(response).get("followerCount").asInt()).isEqualTo(1);
        assertCounts(ana, 1, 0);
        assertCounts(bob, 0, 1);
    }

    @Test
    void repeatedFollowChangesNothing() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        follow(bob, ana);

        HttpResponse<String> response = follow(bob, ana);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("followerCount").asInt()).isEqualTo(1);
        assertCounts(ana, 1, 0);
        assertCounts(bob, 0, 1);
    }

    @Test
    void unknownUserIsNotFound() {
        assertProblem(send("PUT", "/api/v1/users/nobody_" + uniqueUsername() + "/follow", signup()), 404,
                "/problems/user-not-found");
    }

    @Test
    void cannotFollowYourself() {
        TestAccount ana = signup();

        assertProblem(follow(ana, ana), 400, "/problems/cannot-follow-self");
        assertCounts(ana, 0, 0);
    }

    @Test
    void unfollowRemovesTheFollowerAndRepeatingChangesNothing() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        follow(bob, ana);

        JsonNode first = json(unfollow(bob, ana));
        JsonNode second = json(unfollow(bob, ana));

        assertThat(first.get("following").asBoolean()).isFalse();
        assertThat(first.get("followerCount").asInt()).isZero();
        assertThat(second.get("followerCount").asInt()).isZero();
        assertCounts(ana, 0, 0);
        assertCounts(bob, 0, 0);
    }

    @Test
    void concurrentDuplicateFollowsCountOnce() throws Exception {
        TestAccount ana = signup();
        TestAccount bob = signup();

        List<Integer> statuses = inParallel(10, i -> follow(bob, ana).statusCode());

        assertThat(statuses).containsOnly(200);
        assertCounts(ana, 1, 0);
        assertCounts(bob, 0, 1);
        assertNoDrift();
    }

    @Test
    void mutualConcurrentFollowsBothSucceedWithoutDeadlock() throws Exception {
        for (int round = 0; round < 10; round++) {
            TestAccount ana = signup();
            TestAccount bob = signup();

            List<Integer> statuses = inParallel(2, i -> (i == 0 ? follow(ana, bob) : follow(bob, ana)).statusCode());

            assertThat(statuses).containsOnly(200);
            assertCounts(ana, 1, 1);
            assertCounts(bob, 1, 1);
        }
        assertNoDrift();
    }

    @Test
    void interleavedFollowsAndUnfollowsKeepCountsExact() throws Exception {
        TestAccount ana = signup();
        List<TestAccount> fans = List.of(signup(), signup(), signup(), signup());

        inParallel(40, i -> {
            TestAccount fan = fans.get(i % fans.size());
            return (ThreadLocalRandom.current().nextBoolean() ? follow(fan, ana) : unfollow(fan, ana)).statusCode();
        });

        long actual = jdbc.queryForObject("select count(*) from follows where followee_id = ?", Long.class, id(ana));
        assertThat(profileOf(ana).get("followerCount").asLong()).isEqualTo(actual);
        assertNoDrift();
    }

    @Test
    void followersArePaginatedNewestFirst() {
        TestAccount ana = signup();
        List<String> followers = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            TestAccount fan = signup();
            follow(fan, ana);
            followers.addFirst(fan.username());
        }

        JsonNode page1 = json(send("GET", "/api/v1/users/" + ana.username() + "/followers", ana));
        JsonNode page2 = json(send("GET", "/api/v1/users/" + ana.username() + "/followers?cursor="
                + page1.get("nextCursor").asString(), ana));

        assertThat(usernames(page1)).containsExactlyElementsOf(followers.subList(0, 20));
        assertThat(usernames(page2)).containsExactlyElementsOf(followers.subList(20, 25));
        assertThat(page2.get("nextCursor").isNull()).isTrue();
        assertThat(page1.get("items").get(0).get("id").isString()).isTrue();
    }

    @Test
    void aFollowBetweenPagesDoesNotDuplicateEntries() {
        TestAccount ana = signup();
        for (int i = 0; i < 4; i++) {
            follow(signup(), ana);
        }
        JsonNode page1 = json(send("GET", "/api/v1/users/" + ana.username() + "/followers?limit=2", ana));

        follow(signup(), ana);
        JsonNode page2 = json(send("GET", "/api/v1/users/" + ana.username() + "/followers?limit=2&cursor="
                + page1.get("nextCursor").asString(), ana));

        assertThat(usernames(page2)).doesNotContainAnyElementsOf(usernames(page1)).hasSize(2);
    }

    @Test
    void followingListIsNewestFirstAndShowsViewerFollowState() {
        TestAccount bob = signup();
        TestAccount ana = signup();
        TestAccount carl = signup();
        TestAccount viewer = signup();
        follow(bob, ana);
        follow(bob, carl);
        follow(viewer, carl);

        JsonNode page = json(send("GET", "/api/v1/users/" + bob.username() + "/following", viewer));

        assertThat(usernames(page)).containsExactly(carl.username(), ana.username());
        assertThat(page.get("items").get(0).get("followedByMe").asBoolean()).isTrue();
        assertThat(page.get("items").get(1).get("followedByMe").asBoolean()).isFalse();
    }

    @Test
    void listEntriesCarryTheAvatarUrlOrNull() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        TestAccount carl = signup();
        long avatar = uploadAvatarAndConfirm(bob);
        assertThat(Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/me/avatar")))
                .header("Authorization", "Bearer " + bob.accessToken())
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"mediaId\":\"" + avatar + "\"}"))
                .build()).statusCode()).isEqualTo(200);
        follow(bob, ana);
        follow(carl, ana);
        String bobsAvatarUrl = json(send("GET", "/api/v1/users/" + bob.username(), ana)).get("avatarUrl").asString();

        JsonNode page = json(send("GET", "/api/v1/users/" + ana.username() + "/followers", ana));

        assertThat(usernames(page)).containsExactly(carl.username(), bob.username());
        JsonNode items = page.get("items");
        assertThat(items.get(0).get("avatarUrl").isNull()).isTrue();
        assertThat(items.get(1).get("avatarUrl").asString()).isEqualTo(bobsAvatarUrl).endsWith("/originals/" + avatar);
    }

    @Test
    void listsRejectBadCursorsAndLimitsAndUnknownUsers() {
        TestAccount ana = signup();
        String base = "/api/v1/users/" + ana.username() + "/followers";

        assertProblem(send("GET", base + "?cursor=not-a-cursor", ana), 400, "/problems/invalid-cursor");
        assertProblem(send("GET", base + "?limit=51", ana), 400, "/problems/invalid-page-size");
        assertProblem(send("GET", base + "?limit=0", ana), 400, "/problems/invalid-page-size");
        assertProblem(send("GET", "/api/v1/users/nobody_" + uniqueUsername() + "/following", ana), 404,
                "/problems/user-not-found");
    }

    @Test
    void aPageCostsTheSameNumberOfStatementsWhateverItsSize() {
        TestAccount ana = signup();
        TestAccount viewer = signup();
        for (int i = 0; i < 20; i++) {
            TestAccount fan = signup();
            follow(fan, ana);
            if (i % 2 == 0) {
                follow(viewer, fan);
            }
        }

        long small = statementsFor(() -> send("GET", "/api/v1/users/" + ana.username() + "/followers?limit=2", viewer));
        long large = statementsFor(() -> send("GET", "/api/v1/users/" + ana.username() + "/followers?limit=20", viewer));

        assertThat(large).isEqualTo(small).isLessThanOrEqualTo(4);
    }

    @Test
    void profileReportsWhetherTheViewerFollows() {
        TestAccount ana = signup();
        TestAccount bob = signup();

        assertThat(json(send("GET", "/api/v1/users/" + ana.username(), bob)).get("followedByMe").asBoolean()).isFalse();
        follow(bob, ana);
        assertThat(json(send("GET", "/api/v1/users/" + ana.username(), bob)).get("followedByMe").asBoolean()).isTrue();
        assertThat(json(send("GET", "/api/v1/users/" + ana.username(), ana)).get("followedByMe").asBoolean()).isFalse();
    }

    private long statementsFor(Runnable request) {
        long before = sqlStatements.count();
        request.run();
        return sqlStatements.count() - before;
    }

    /** The drift check from docs/architecture/counters.md must find nothing. */
    private void assertNoDrift() {
        Long drifted = jdbc.queryForObject("""
                SELECT count(*) FROM users u
                WHERE u.follower_count <> (SELECT count(*) FROM follows f WHERE f.followee_id = u.id)
                   OR u.following_count <> (SELECT count(*) FROM follows f WHERE f.follower_id = u.id)""", Long.class);
        assertThat(drifted).isZero();
    }

    private void assertCounts(TestAccount account, int followers, int following) {
        JsonNode profile = profileOf(account);
        assertThat(profile.get("followerCount").asInt()).as("followers of " + account.username()).isEqualTo(followers);
        assertThat(profile.get("followingCount").asInt()).as("following of " + account.username()).isEqualTo(following);
    }

    private JsonNode profileOf(TestAccount account) {
        return json(send("GET", "/api/v1/users/" + account.username(), account));
    }

    private HttpResponse<String> follow(TestAccount viewer, TestAccount target) {
        return send("PUT", "/api/v1/users/" + target.username() + "/follow", viewer);
    }

    private HttpResponse<String> unfollow(TestAccount viewer, TestAccount target) {
        return send("DELETE", "/api/v1/users/" + target.username() + "/follow", viewer);
    }

    private HttpResponse<String> send(String method, String path, TestAccount as) {
        return Http.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + as.accessToken())
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build());
    }

    private static long id(TestAccount account) {
        return Long.parseLong(account.id());
    }

    private static List<String> usernames(JsonNode page) {
        return page.get("items").valueStream().map(item -> item.get("username").asString()).toList();
    }

    private static <T> List<T> inParallel(int tasks, java.util.function.IntFunction<T> task) throws Exception {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                int index = i;
                futures.add(executor.submit(() -> task.apply(index)));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
