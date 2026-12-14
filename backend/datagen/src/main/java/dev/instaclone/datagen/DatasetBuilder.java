package dev.instaclone.datagen;

import dev.instaclone.datagen.core.Distributions;
import dev.instaclone.datagen.core.PasswordHashes;
import dev.instaclone.datagen.core.Streams;
import dev.instaclone.datagen.core.SyntheticIds;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Builds a {@link Dataset} from {@link DatasetParams}. Pure computation: no clock, no I/O, every
 * random draw from a named stream, iteration always by ascending index.
 */
public final class DatasetBuilder {

    /** Follow counts that load tests read feeds for; each gets pinned users. */
    static final int[] BUCKETS = {50, 500, 2000};
    static final int BUCKET_USERS = 110;
    static final int MAX_FOLLOWS = 5_000;
    /** Most media per post is 1 or 2 (mean about 2), up to 10. */
    private static final double[] MEDIA_PER_POST = cumulative(50, 22, 10, 6, 4, 3, 2, 1, 1, 1);
    private static final long DAY_MS = Duration.ofDays(1).toMillis();
    /** Sort keys pack (time offset << 28 | index): up to 268M rows and 397 days fit in 63 bits. */
    private static final int INDEX_BITS = 28;

    private final DatasetParams params;
    private final Streams streams;
    private final int n;

    public DatasetBuilder(DatasetParams params) {
        this.params = params;
        this.streams = new Streams(params.seed());
        this.n = params.users();
    }

    public Dataset build() {
        byte[] salt = new byte[16];
        streams.stream("password-salt").nextBytes(salt);
        String passwordHash = PasswordHashes.argon2id(params.password(), salt);

        // Users: created during the year before the activity window, ids growing with the index.
        long usersStart = params.windowStartMs() - 365 * DAY_MS;
        long step = Math.max(1, 365 * DAY_MS / n);
        long[] userId = new long[n];
        long[] userCreated = new long[n];
        String[] username = new String[n];
        String[] displayName = new String[n];
        String[] bio = new String[n];
        SplittableRandom users = streams.stream("users");
        for (int i = 0; i < n; i++) {
            userCreated[i] = usersStart + i * step + users.nextLong(step);
            userId[i] = SyntheticIds.tsid(userCreated[i], i);
            String first = SyntheticText.FIRST_NAMES[users.nextInt(SyntheticText.FIRST_NAMES.length)];
            String last = SyntheticText.LAST_NAMES[users.nextInt(SyntheticText.LAST_NAMES.length)];
            username[i] = Dataset.username(first, last, i);
            displayName[i] = users.nextDouble() < 0.7 ? first + " " + last : null;
            bio[i] = users.nextDouble() < 0.4 ? SyntheticText.BIOS[users.nextInt(SyntheticText.BIOS.length)] : null;
        }

        int[] celebrities = distinctUsers(streams.stream("celebrities"), params.celebrities(), new boolean[n]);
        boolean[] taken = new boolean[n];
        for (int c : celebrities) {
            taken[c] = true;
        }
        Map<Integer, int[]> buckets = new LinkedHashMap<>();
        int[] feasible = Arrays.stream(BUCKETS).filter(b -> b <= (n - 1) / 2).toArray();
        int perBucket = feasible.length == 0 ? 0 : Math.min(BUCKET_USERS, n / (20 * feasible.length));
        SplittableRandom bucketStream = streams.stream("buckets");
        for (int bucket : feasible) {
            buckets.put(bucket, distinctUsers(bucketStream, perBucket, taken));
        }

        int[] outDegree = outDegrees(buckets);
        double[] popularity = popularity(celebrities, outDegree);

        // Follow graph: weighted sampling without replacement, followees sorted per follower.
        int[] followOffsets = new int[n + 1];
        for (int i = 0; i < n; i++) {
            followOffsets[i + 1] = followOffsets[i] + outDegree[i];
        }
        int[] followTargets = new int[followOffsets[n]];
        int[] followers = new int[n];
        int[] following = outDegree.clone();
        Distributions.Alias alias = new Distributions.Alias(popularity);
        SplittableRandom graph = streams.stream("follows");
        int[] mark = new int[n];
        for (int i = 0; i < n; i++) {
            int d = outDegree[i];
            int from = followOffsets[i];
            int filled = 0;
            long attempts = 0;
            long maxAttempts = 50L * d + 100;
            while (filled < d && attempts++ < maxAttempts) {
                int j = alias.draw(graph);
                if (j != i && mark[j] != i + 1) {
                    mark[j] = i + 1;
                    followTargets[from + filled++] = j;
                }
            }
            // Very large follow counts in small datasets: fill the rest in index order from a random start.
            for (int j = graph.nextInt(n); filled < d; j = (j + 1) % n) {
                if (j != i && mark[j] != i + 1) {
                    mark[j] = i + 1;
                    followTargets[from + filled++] = j;
                }
            }
            Arrays.sort(followTargets, from, from + d);
            for (int k = from; k < from + d; k++) {
                followers[followTargets[k]]++;
            }
        }

        // Posts: per-user counts from a heavy-tailed activity weight, then sorted by time.
        int[] postCount = postCounts(celebrities);
        int total = Arrays.stream(postCount).sum();
        long windowStart = params.windowStartMs();
        long windowMs = params.anchorMs() - windowStart;
        long[] keys = new long[total];
        int[] genAuthor = new int[total];
        SplittableRandom postTimes = streams.stream("post-times");
        for (int i = 0, p = 0; i < n; i++) {
            for (int k = 0; k < postCount[i]; k++, p++) {
                keys[p] = (postTimes.nextLong(windowMs) << INDEX_BITS) | p;
                genAuthor[p] = i;
            }
        }
        Arrays.sort(keys);
        long[] postId = new long[total];
        int[] postAuthor = new int[total];
        long[] postCreated = new long[total];
        byte[] postMediaCount = new byte[total];
        short[] postCaption = new short[total];
        SplittableRandom postShape = streams.stream("post-shape");
        long mediaTotal = 0;
        for (int p = 0; p < total; p++) {
            postCreated[p] = windowStart + (keys[p] >>> INDEX_BITS);
            postAuthor[p] = genAuthor[(int) (keys[p] & ((1L << INDEX_BITS) - 1))];
            postId[p] = SyntheticIds.tsid(postCreated[p], p);
            postMediaCount[p] = (byte) (Distributions.pick(postShape, MEDIA_PER_POST) + 1);
            postCaption[p] = (short) postShape.nextInt(SyntheticText.CAPTIONS.length);
            mediaTotal += postMediaCount[p];
        }

        // Likes (about 5 per post) and comments (about 1) lean towards popular authors.
        int[] postLikes = activity(postAuthor, followers, 0.6, 5.0, streams.stream("like-counts"));
        int[] postComments = activity(postAuthor, followers, 0.4, 1.0, streams.stream("comment-counts"));
        long likeTotal = Arrays.stream(postLikes).asLongStream().sum();

        int commentTotal = Arrays.stream(postComments).sum();
        long[] commentKeys = new long[commentTotal];
        int[] genPost = new int[commentTotal];
        int[] genAuthorOfComment = new int[commentTotal];
        short[] genText = new short[commentTotal];
        SplittableRandom comments = streams.stream("comments");
        for (int p = 0, c = 0; p < total; p++) {
            for (int k = 0; k < postComments[p]; k++, c++) {
                long offset = postCreated[p] - windowStart + after(comments, postCreated[p]);
                commentKeys[c] = (offset << INDEX_BITS) | c;
                genPost[c] = p;
                genAuthorOfComment[c] = comments.nextInt(n);
                genText[c] = (short) comments.nextInt(SyntheticText.COMMENTS.length);
            }
        }
        Arrays.sort(commentKeys);
        long[] commentId = new long[commentTotal];
        int[] commentPost = new int[commentTotal];
        int[] commentAuthor = new int[commentTotal];
        long[] commentCreated = new long[commentTotal];
        short[] commentText = new short[commentTotal];
        for (int c = 0; c < commentTotal; c++) {
            int g = (int) (commentKeys[c] & ((1L << INDEX_BITS) - 1));
            commentCreated[c] = windowStart + (commentKeys[c] >>> INDEX_BITS);
            commentId[c] = SyntheticIds.tsid(commentCreated[c], c);
            commentPost[c] = genPost[g];
            commentAuthor[c] = genAuthorOfComment[g];
            commentText[c] = genText[g];
        }

        return new Dataset(params, passwordHash, userId, userCreated, username, displayName, bio, followers, following,
                postCount, celebrities, buckets, followOffsets, followTargets, postId, postAuthor, postCreated,
                postMediaCount, postCaption, postLikes, postComments, mediaTotal, likeTotal, commentId, commentPost,
                commentAuthor, commentCreated, commentText);
    }

    /** Milliseconds after {@code createdMs}, never past the anchor. */
    long after(SplittableRandom random, long createdMs) {
        long room = params.anchorMs() - createdMs;
        return room <= 1 ? 0 : random.nextLong(room);
    }

    /** Log-normal follows per user (mean = avgFollows), pinned buckets exact, clamped to [0, 5000]. */
    private int[] outDegrees(Map<Integer, int[]> buckets) {
        int max = Math.min(MAX_FOLLOWS, n - 1);
        double sigma = 1.0;
        double median = params.avgFollows() / Math.exp(sigma * sigma / 2);
        SplittableRandom random = streams.stream("out-degree");
        double[] raw = new double[n];
        for (int i = 0; i < n; i++) {
            raw[i] = Distributions.logNormal(random, median, sigma);
        }
        boolean[] pinned = new boolean[n];
        long pinnedSum = 0;
        int[] degree = new int[n];
        for (Map.Entry<Integer, int[]> bucket : buckets.entrySet()) {
            for (int user : bucket.getValue()) {
                pinned[user] = true;
                degree[user] = bucket.getKey();
                pinnedSum += bucket.getKey();
            }
        }
        double freeSum = 0;
        for (int i = 0; i < n; i++) {
            if (!pinned[i]) {
                freeSum += raw[i];
            }
        }
        double scale = freeSum == 0 ? 0 : Math.max(0, (double) params.avgFollows() * n - pinnedSum) / freeSum;
        for (int i = 0; i < n; i++) {
            if (!pinned[i]) {
                degree[i] = (int) Math.min(max, Math.round(raw[i] * scale));
            }
        }
        return degree;
    }

    /**
     * How likely each user is to be followed. Regular users: log-normal (median 30% of the mean
     * follows) capped at 5,000 or 5% of users; celebrities: weighted so their expected followers
     * land between 15% and 45% of all users (15k-45k at the default size).
     */
    private double[] popularity(int[] celebrities, int[] outDegree) {
        SplittableRandom random = streams.stream("popularity");
        double cap = Math.max(1, Math.min(MAX_FOLLOWS, 0.05 * n));
        double[] weight = new double[n];
        double regular = 0;
        for (int i = 0; i < n; i++) {
            weight[i] = Math.min(cap, Distributions.logNormal(random, Math.max(1, 0.3 * params.avgFollows()), 1.55));
            regular += weight[i];
        }
        double edges = Arrays.stream(outDegree).asLongStream().sum();
        double[] target = new double[celebrities.length];
        double celebrityEdges = 0;
        for (int c = 0; c < celebrities.length; c++) {
            target[c] = n * (0.15 + 0.30 * random.nextDouble());
            celebrityEdges += target[c];
        }
        for (int c = 0; c < celebrities.length; c++) {
            int user = celebrities[c];
            regular -= weight[user];
            weight[user] = 0;
        }
        double regularEdges = Math.max(1, edges - celebrityEdges);
        for (int c = 0; c < celebrities.length; c++) {
            weight[celebrities[c]] = target[c] * regular / regularEdges;
        }
        return weight;
    }

    /** Posts per user ~ heavy-tailed activity (celebrities post 5x as much), summing to about --posts. */
    private int[] postCounts(int[] celebrities) {
        SplittableRandom random = streams.stream("activity");
        double[] activity = new double[n];
        double sum = 0;
        for (int i = 0; i < n; i++) {
            activity[i] = Distributions.logNormal(random, 1, 1.2);
        }
        for (int c : celebrities) {
            activity[c] *= 5;
        }
        for (double a : activity) {
            sum += a;
        }
        int[] counts = new int[n];
        for (int i = 0; i < n; i++) {
            double expected = params.posts() * activity[i] / sum;
            counts[i] = (int) expected + (random.nextDouble() < expected - Math.floor(expected) ? 1 : 0);
        }
        return counts;
    }

    /** Per-post Poisson counts averaging {@code mean}, weighted by 1 + followers(author)^exponent. */
    private int[] activity(int[] postAuthor, int[] followers, double exponent, double mean, SplittableRandom random) {
        int total = postAuthor.length;
        double[] weight = new double[total];
        double sum = 0;
        for (int p = 0; p < total; p++) {
            weight[p] = 1 + Math.pow(followers[postAuthor[p]], exponent);
            sum += weight[p];
        }
        double average = total == 0 ? 1 : sum / total;
        int[] counts = new int[total];
        for (int p = 0; p < total; p++) {
            counts[p] = Math.min(n - 1, Distributions.poisson(random, mean * weight[p] / average));
        }
        return counts;
    }

    /** {@code count} distinct users not yet {@code taken} (marked as taken), ascending. */
    private int[] distinctUsers(SplittableRandom random, int count, boolean[] taken) {
        int[] chosen = new int[count];
        for (int c = 0; c < count; ) {
            int user = random.nextInt(n);
            if (!taken[user]) {
                taken[user] = true;
                chosen[c++] = user;
            }
        }
        Arrays.sort(chosen);
        return chosen;
    }

    private static double[] cumulative(double... weights) {
        double[] result = new double[weights.length];
        double running = 0;
        for (int i = 0; i < weights.length; i++) {
            running += weights[i];
            result[i] = running;
        }
        return result;
    }
}
