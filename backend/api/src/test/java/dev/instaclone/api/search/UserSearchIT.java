package dev.instaclone.api.search;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.id.IdGenerator;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class UserSearchIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    UserSearchService search;

    @Autowired
    TransactionTemplate transactions;

    @Test
    void matchesUsernamePrefixesOnly() {
        String p = prefix();
        TestAccount viewer = signup();
        insertUser(p + "ana_dev", p + "zed@example.com", 0);
        insertUser(p + "anabel", null, 0);
        insertUser("ban" + p + "ana", null, 0);

        assertThat(usernames(search(viewer, p + "ana"))).containsExactlyInAnyOrder(p + "ana_dev", p + "anabel");
        assertThat(usernames(search(viewer, p + "zed"))).isEmpty();
        JsonNode first = search(viewer, p + "ana_dev").get("items").get(0);
        assertThat(first.get("id").isString()).isTrue();
        assertThat(first.get("followerCount").asLong()).isZero();
        assertThat(first.has("displayName")).isTrue();
    }

    @Test
    void normalizesTheQueryAndMatchesUnderscoreLiterally() {
        String p = prefix();
        TestAccount viewer = signup();
        insertUser(p + "a_b1", null, 0);
        insertUser(p + "axb1", null, 0);

        assertThat(usernames(search(viewer, " @" + p.toUpperCase() + "A ")))
                .containsExactlyInAnyOrder(p + "a_b1", p + "axb1");
        assertThat(usernames(search(viewer, p + "a_"))).containsExactly(p + "a_b1");
        assertThat(search(viewer, p + "a%").get("items")).isEmpty();
        assertThat(search(viewer, "a".repeat(31)).get("items")).isEmpty();
    }

    @Test
    void rejectsShortQueriesBadLimitsAndAnonymousCallers() {
        TestAccount viewer = signup();

        assertProblem(getAuthenticated("/api/v1/search/users?q=a", viewer.accessToken()), 400, "/problems/validation");
        assertProblem(getAuthenticated("/api/v1/search/users?q=%40", viewer.accessToken()), 400, "/problems/validation");
        assertProblem(getAuthenticated("/api/v1/search/users?q=an&limit=21", viewer.accessToken()), 400,
                "/problems/validation");
        assertProblem(getAuthenticated("/api/v1/search/users?q=an&limit=0", viewer.accessToken()), 400,
                "/problems/validation");
        assertProblem(get("/api/v1/search/users?q=an"), 401, "/problems/unauthenticated");
        assertThat(getAuthenticated("/api/v1/search/users?q=an", viewer.accessToken()).statusCode()).isEqualTo(200);
    }

    // Follower counts are set directly below, so these run in a rolled-back transaction: other
    // tests check that counters match the follows table across the whole database.

    @Test
    void ranksExactMatchFirstThenFollowersThenAlphabetically() {
        String p = prefix();
        rolledBack(tx -> {
            insertUser(p + "ana", null, 2);
            insertUser(p + "ana_dev", null, 500);
            insertUser(p + "anabel", null, 10);
            insertUser(p + "anb", null, 0);
            insertUser(p + "ana_x", null, 0);

            assertThat(names(search.search(p + "ana", null))).containsExactly(p + "ana", p + "ana_dev", p + "anabel",
                    p + "ana_x");
            assertThat(names(search.search(p + "an", null))).containsExactly(p + "ana_dev", p + "anabel", p + "ana",
                    p + "ana_x", p + "anb");
        });
    }

    @Test
    void returnsTenByDefaultAndUpToTwentyOnRequest() {
        String p = prefix();
        rolledBack(tx -> {
            for (int i = 0; i < 30; i++) {
                insertUser(p + "user" + i, null, 0);
            }

            assertThat(search.search(p + "user", null)).hasSize(10);
            assertThat(search.search(p + "user", 20)).hasSize(20);
        });
    }

    /**
     * 100,000 users with a power-law follower distribution: the query must use the username index
     * and answer 2- and 3-character prefixes within 100 ms at the 95th percentile. Prints the
     * numbers recorded in docs/benchmarks/user-search.md.
     */
    @Test
    void staysFastOnAHundredThousandUsers() {
        String[] syllables = {"an", "ma", "ri", "jo", "li", "ka", "to", "ne", "sa", "mi", "el", "da", "lu", "be", "vi",
            "co"};
        rolledBack(tx -> {
            long firstId = ids.next();
            jdbc.update("""
                    INSERT INTO users (id, username, email, password_hash, created_at, updated_at, follower_count)
                    SELECT ? + n,
                           s[1 + (n % 16)] || s[1 + ((n / 16) % 16)] || s[1 + ((n / 256) % 16)] || '_' || n,
                           'perf_' || n || '@example.com', 'x', now(), now(),
                           least(floor(1 / power(1 - random(), 1 / 1.16))::bigint - 1, 5000000)
                    FROM generate_series(1, 100000) n, (SELECT ?::text[] AS s) syl""",
                    firstId, syllables);
            jdbc.execute("ANALYZE users");

            String plan = String.join("\n", jdbc.queryForList("EXPLAIN " + UserSearchService.SEARCH_SQL
                    .replace(":q", "'an'").replace(":limit", "10"), String.class));
            assertThat(plan).contains("uq_users_username");

            Random random = new Random(42);
            List<Long> nanos = new ArrayList<>();
            for (int i = 0; i < 500; i++) {
                String first = syllables[random.nextInt(16)];
                String query = i % 2 == 0 ? first : first + syllables[random.nextInt(16)].charAt(0);
                long start = System.nanoTime();
                search.search(query, null);
                nanos.add(System.nanoTime() - start);
            }
            long[] sorted = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
            double p50 = sorted[sorted.length / 2] / 1e6;
            double p95 = sorted[(int) Math.ceil(sorted.length * 0.95) - 1] / 1e6;
            System.out.printf("user-search benchmark: 100000 users, 500 queries, p50=%.2f ms, p95=%.2f ms, max=%.2f ms%n",
                    p50, p95, sorted[sorted.length - 1] / 1e6);
            System.out.println("user-search plan:\n" + plan);
            assertThat(p95).isLessThan(100);
        });
    }

    private void rolledBack(Consumer<Object> work) {
        transactions.executeWithoutResult(status -> {
            work.accept(status);
            status.setRollbackOnly();
        });
    }

    private void insertUser(String username, String email, long followers) {
        jdbc.update("insert into users (id, username, email, password_hash, created_at, updated_at, follower_count) "
                + "values (?, ?, ?, 'x', now(), now(), ?)", ids.next(), username,
                email == null ? username + "@example.com" : email, followers);
    }

    /** A per-test username prefix so tests sharing the database never see each other's users. */
    private static String prefix() {
        return "s" + uniqueUsername().substring(1, 7);
    }

    private JsonNode search(TestAccount viewer, String query) {
        return json(getAuthenticated("/api/v1/search/users?q=" + java.net.URLEncoder.encode(query,
                java.nio.charset.StandardCharsets.UTF_8), viewer.accessToken()));
    }

    private static List<String> usernames(JsonNode response) {
        return response.get("items").valueStream().map(item -> item.get("username").asString()).toList();
    }

    private static List<String> names(List<UserSearchResult> results) {
        return results.stream().map(UserSearchResult::username).toList();
    }
}
