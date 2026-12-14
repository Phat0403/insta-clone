package dev.instaclone.datagen;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What was generated, for load tests and people: parameters, row counts, the users pinned to each
 * follow-count bucket, the celebrities and the pool images. Written as JSON by the CLI.
 */
public record Manifest(
        long seed,
        int users,
        int targetPosts,
        int avgFollows,
        int celebrityCount,
        int windowDays,
        Instant anchor,
        String emailDomain,
        Map<String, Long> rows,
        Map<String, List<UserRef>> buckets,
        List<UserRef> celebrities,
        List<String> poolKeys,
        double seconds) {

    public record UserRef(String id, String username, String email, int following, int followers) {
    }

    static Manifest of(Dataset data, Map<String, Long> rows, List<ImagePool.PoolImage> pool, double seconds) {
        DatasetParams p = data.params;
        Map<String, List<UserRef>> buckets = new LinkedHashMap<>();
        data.buckets.forEach((size, users) -> buckets.put(Integer.toString(size),
                Arrays.stream(users).mapToObj(i -> ref(data, i)).toList()));
        return new Manifest(p.seed(), p.users(), p.posts(), p.avgFollows(), p.celebrities(), p.windowDays(), p.anchor(),
                SyntheticText.EMAIL_DOMAIN, rows, buckets,
                Arrays.stream(data.celebrities).mapToObj(i -> ref(data, i)).toList(),
                pool.stream().map(ImagePool.PoolImage::key).toList(), seconds);
    }

    private static UserRef ref(Dataset data, int index) {
        String username = data.username[index];
        return new UserRef(Long.toString(data.userId[index]), username, Dataset.email(username),
                data.following[index], data.followers[index]);
    }
}
