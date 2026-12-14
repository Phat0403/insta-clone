package dev.instaclone.datagen;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

class DatasetBuilderTest {

    static final String PASSWORD = "synthetic password";
    static DatasetParams params;
    static Dataset data;

    @BeforeAll
    static void build() {
        params = new DatasetParams(42, 10_000, 50_000, 100, 5, 90, DatasetParams.DEFAULT_ANCHOR, PASSWORD);
        data = new DatasetBuilder(params).build();
    }

    @Test
    void theSameSeedBuildsTheSameUsers() {
        Dataset again = new DatasetBuilder(params).build();

        assertThat(again.userId).isEqualTo(data.userId);
        assertThat(again.userCreated).isEqualTo(data.userCreated);
        assertThat(again.username).isEqualTo(data.username);
        assertThat(again.displayName).isEqualTo(data.displayName);
        assertThat(again.passwordHash).isEqualTo(data.passwordHash);
        assertThat(again.followTargets).isEqualTo(data.followTargets);
        assertThat(again.postId).isEqualTo(data.postId);
        assertThat(again.commentId).isEqualTo(data.commentId);
        assertThat(new HashSet<>(Arrays.asList(data.username))).hasSize(data.userCount());
        assertThat(data.username).allMatch(name -> name.matches("[a-z0-9._]{3,30}"));
        assertThat(Dataset.username("Nora", "Ivanova", 1497)).isEqualTo("nora.ivanova1497");
        assertThat(Dataset.email("nora.ivanova1497")).isEqualTo("nora.ivanova1497@synthetic.invalid");
    }

    @Test
    void theSharedHashAcceptsTheSyntheticPasswordWithTheApisEncoder() {
        Argon2PasswordEncoder api = new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);

        assertThat(api.matches(PASSWORD, data.passwordHash)).isTrue();
        assertThat(api.matches("wrong password", data.passwordHash)).isFalse();
        assertThat(api.upgradeEncoding(data.passwordHash)).isFalse();
    }

    @Test
    void theFollowGraphIsValidAndShapedAsConfigured() {
        int n = data.userCount();
        Set<Long> edges = new HashSet<>();
        for (int i = 0; i < n; i++) {
            for (int k = data.followOffsets[i]; k < data.followOffsets[i + 1]; k++) {
                int j = data.followTargets[k];
                assertThat(j).isNotEqualTo(i);
                assertThat(edges.add((long) i * n + j)).as("duplicate edge %d -> %d", i, j).isTrue();
            }
        }
        double average = (double) data.followCount() / n;
        assertThat(average).isBetween(90.0, 110.0);

        int[] followers = data.followers.clone();
        Arrays.sort(followers);
        assertThat(followers[n / 2]).as("median followers").isLessThan(100);
        for (int celebrity : data.celebrities) {
            assertThat(data.followers[celebrity]).as("celebrity followers").isBetween(1_000, 5_000);
        }
        assertThat(data.celebrities).hasSize(5);
        long regularOverCelebrityFloor = Arrays.stream(followers).filter(f -> f >= 1_000).count();
        assertThat(regularOverCelebrityFloor).as("only celebrities reach the celebrity range").isEqualTo(5);

        assertThat(data.buckets).containsOnlyKeys(50, 500, 2000);
        data.buckets.forEach((size, users) -> {
            assertThat(users).hasSizeGreaterThanOrEqualTo(80);
            for (int user : users) {
                assertThat(data.following[user]).isEqualTo(size);
            }
        });
    }

    @Test
    void postsHaveOneToTenMediaAndActivityStaysInTheWindowAfterThePost() {
        long windowStart = params.windowStartMs();
        long anchor = params.anchorMs();

        assertThat(data.postTotal()).isBetween(49_000, 51_000);
        assertThat(Arrays.stream(data.postCount).sum()).isEqualTo(data.postTotal());
        assertThat(data.postId).isSorted();
        for (int p = 0; p < data.postTotal(); p++) {
            assertThat(data.postMediaCount[p]).isBetween((byte) 1, (byte) 10);
            assertThat(data.postCreated[p]).isBetween(windowStart, anchor);
            assertThat(data.postCreated[p]).isGreaterThan(data.userCreated[data.postAuthor[p]]);
        }
        assertThat((double) data.mediaTotal / data.postTotal()).isBetween(1.8, 2.6);
        assertThat((double) data.likeTotal / data.postTotal()).isBetween(4.5, 5.5);

        assertThat(data.commentId).isSorted();
        assertThat(Arrays.stream(data.postComments).sum()).isEqualTo(data.commentTotal());
        for (int c = 0; c < data.commentTotal(); c++) {
            assertThat(data.commentCreated[c]).isGreaterThanOrEqualTo(data.postCreated[data.commentPost[c]])
                    .isLessThanOrEqualTo(anchor);
        }
        assertThat(Instant.ofEpochMilli(data.userCreated[data.userCount() - 1])).isBefore(params.anchor());
    }
}
