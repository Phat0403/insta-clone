package dev.instaclone.datagen;

import dev.instaclone.datagen.core.Streams;
import dev.instaclone.datagen.core.SyntheticIds;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyManager;

/**
 * Streams a {@link Dataset} into Postgres with {@code COPY ... FROM STDIN (FORMAT csv)}, table by
 * table in foreign-key order, rows in primary-key order, committing every {@value #CHUNK_ROWS}
 * rows. Counters are already in the rows, so nothing is updated afterwards.
 */
public final class DatasetWriter {

    static final int CHUNK_ROWS = 250_000;
    private static final String GENERATED_TABLES =
            "'users', 'follows', 'media', 'posts', 'post_media', 'post_likes', 'comments'";

    private final DataSource dataSource;
    private final PrintStream out;
    private final boolean fastIndexes;

    /**
     * @param fastIndexes drop the generated tables' secondary indexes (not those backing
     *     constraints) before loading and rebuild them afterwards: much faster for large datasets
     */
    public DatasetWriter(DataSource dataSource, PrintStream out, boolean fastIndexes) {
        this.dataSource = dataSource;
        this.out = out;
        this.fastIndexes = fastIndexes;
    }

    /** Writes everything; returns rows per table, in load order. */
    public Map<String, Long> write(Dataset data, List<ImagePool.PoolImage> pool) throws SQLException {
        Map<String, Long> rows = new LinkedHashMap<>();
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            CopyManager copy = connection.unwrap(PGConnection.class).getCopyAPI();
            Streams streams = new Streams(data.params.seed());
            List<String> dropped = fastIndexes ? dropSecondaryIndexes(connection) : List.of();
            rows.put("users", table(connection, copy, "users", "id, username, email, password_hash, created_at, "
                    + "updated_at, display_name, bio, post_count, follower_count, following_count", csv -> users(data, csv)));
            rows.put("follows", table(connection, copy, "follows", "follower_id, followee_id, created_at",
                    csv -> follows(data, csv, streams.stream("follow-times"))));
            rows.put("media", table(connection, copy, "media", "id, owner_id, status, content_type, declared_size, "
                    + "size_bytes, object_key, created_at, uploaded_at, attached_at",
                    csv -> media(data, pool, csv, streams.stream("media-pool"))));
            rows.put("posts", table(connection, copy, "posts", "id, author_id, caption, created_at, like_count, "
                    + "comment_count", csv -> posts(data, csv)));
            rows.put("post_media", table(connection, copy, "post_media", "post_id, media_id, position",
                    csv -> postMedia(data, csv)));
            rows.put("post_likes", table(connection, copy, "post_likes", "post_id, user_id, created_at",
                    csv -> likes(data, csv, streams.stream("likers"))));
            rows.put("comments", table(connection, copy, "comments", "id, post_id, author_id, text, created_at",
                    csv -> comments(data, csv)));
            if (!dropped.isEmpty()) {
                rebuild(connection, dropped);
            }
            long start = System.nanoTime();
            try (Statement statement = connection.createStatement()) {
                statement.execute("ANALYZE");
            }
            connection.commit();
            out.printf("%-11s %s%n", "ANALYZE", seconds(start));
        }
        return rows;
    }

    /** Returns the dropped definitions; printed first so a crash in between can be repaired by hand. */
    private List<String> dropSecondaryIndexes(Connection connection) throws SQLException {
        List<String> definitions = new java.util.ArrayList<>();
        List<String> names = new java.util.ArrayList<>();
        try (Statement statement = connection.createStatement();
                java.sql.ResultSet indexes = statement.executeQuery("""
                        SELECT i.indexname, i.indexdef FROM pg_indexes i
                        WHERE i.schemaname = 'public' AND i.tablename IN (%s)
                          AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conname = i.indexname)
                        ORDER BY i.tablename, i.indexname""".formatted(GENERATED_TABLES))) {
            while (indexes.next()) {
                names.add(indexes.getString(1));
                definitions.add(indexes.getString(2));
            }
        }
        out.println("fast-indexes: dropping these and recreating them after the load:");
        definitions.forEach(d -> out.println("  " + d + ";"));
        try (Statement statement = connection.createStatement()) {
            for (String name : names) {
                statement.execute("DROP INDEX " + name);
            }
        }
        connection.commit();
        return definitions;
    }

    private void rebuild(Connection connection, List<String> definitions) throws SQLException {
        long start = System.nanoTime();
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET maintenance_work_mem = '512MB'");
            for (String definition : definitions) {
                statement.execute(definition);
            }
        }
        connection.commit();
        out.printf("%-11s %,13d indexes %s%n", "indexes", definitions.size(), seconds(start));
    }

    private interface Rows {
        void write(Csv csv) throws SQLException, IOException;
    }

    private long table(Connection connection, CopyManager copy, String table, String columns, Rows rows)
            throws SQLException {
        long start = System.nanoTime();
        Csv csv = new Csv(connection, copy, "COPY " + table + " (" + columns + ") FROM STDIN (FORMAT csv)");
        try {
            rows.write(csv);
            csv.flush();
        } catch (IOException e) {
            throw new SQLException("COPY into " + table + " failed", e);
        }
        out.printf("%-11s %,13d rows %s%n", table, csv.total, seconds(start));
        return csv.total;
    }

    private static void users(Dataset data, Csv csv) throws SQLException, IOException {
        for (int i = 0; i < data.userCount(); i++) {
            String created = time(data.userCreated[i]);
            csv.row(data.userId[i], data.username[i], Dataset.email(data.username[i]), data.passwordHash, created, created,
                    data.displayName[i], data.bio[i], data.postCount[i], data.followers[i], data.following[i]);
        }
    }

    private static void follows(Dataset data, Csv csv, SplittableRandom times) throws SQLException, IOException {
        long anchor = data.params.anchorMs();
        for (int i = 0; i < data.userCount(); i++) {
            for (int k = data.followOffsets[i]; k < data.followOffsets[i + 1]; k++) {
                int j = data.followTargets[k];
                long earliest = Math.max(data.userCreated[i], data.userCreated[j]);
                long followed = earliest + times.nextLong(Math.max(1, anchor - earliest));
                csv.row(data.userId[i], data.userId[j], time(followed));
            }
        }
    }

    /** Media rows in post order; ids share the post's millisecond and grow with the running count. */
    private static void media(Dataset data, List<ImagePool.PoolImage> pool, Csv csv, SplittableRandom picks)
            throws SQLException, IOException {
        long sequence = 0;
        for (int p = 0; p < data.postTotal(); p++) {
            String created = time(data.postCreated[p]);
            for (int k = 0; k < data.postMediaCount[p]; k++, sequence++) {
                ImagePool.PoolImage image = pool.get(picks.nextInt(pool.size()));
                csv.row(SyntheticIds.tsid(data.postCreated[p], sequence), data.userId[data.postAuthor[p]], "UPLOADED",
                        "image/jpeg", image.sizeBytes(), image.sizeBytes(), image.key(), created, created, created);
            }
        }
    }

    private static void posts(Dataset data, Csv csv) throws SQLException, IOException {
        for (int p = 0; p < data.postTotal(); p++) {
            csv.row(data.postId[p], data.userId[data.postAuthor[p]], SyntheticText.CAPTIONS[data.postCaption[p]],
                    time(data.postCreated[p]), data.postLikes[p], data.postComments[p]);
        }
    }

    private static void postMedia(Dataset data, Csv csv) throws SQLException, IOException {
        long sequence = 0;
        for (int p = 0; p < data.postTotal(); p++) {
            for (int k = 0; k < data.postMediaCount[p]; k++, sequence++) {
                csv.row(data.postId[p], SyntheticIds.tsid(data.postCreated[p], sequence), k);
            }
        }
    }

    /** Distinct likers per post (ascending, for primary-key order), each after the post was published. */
    private static void likes(Dataset data, Csv csv, SplittableRandom random) throws SQLException, IOException {
        int n = data.userCount();
        long anchor = data.params.anchorMs();
        int[] mark = new int[n];
        int[] likers = new int[n];
        for (int p = 0; p < data.postTotal(); p++) {
            int count = data.postLikes[p];
            int filled = 0;
            for (long attempts = 0; filled < count && attempts < 50L * count + 100; attempts++) {
                int user = random.nextInt(n);
                if (mark[user] != p + 1) {
                    mark[user] = p + 1;
                    likers[filled++] = user;
                }
            }
            for (int user = random.nextInt(n); filled < count; user = (user + 1) % n) {
                if (mark[user] != p + 1) {
                    mark[user] = p + 1;
                    likers[filled++] = user;
                }
            }
            Arrays.sort(likers, 0, count);
            long created = data.postCreated[p];
            for (int k = 0; k < count; k++) {
                long liked = created + (anchor - created <= 1 ? 0 : random.nextLong(anchor - created));
                csv.row(data.postId[p], data.userId[likers[k]], time(liked));
            }
        }
    }

    private static void comments(Dataset data, Csv csv) throws SQLException, IOException {
        for (int c = 0; c < data.commentTotal(); c++) {
            csv.row(data.commentId[c], data.postId[data.commentPost[c]], data.userId[data.commentAuthor[c]],
                    SyntheticText.COMMENTS[data.commentText[c]], time(data.commentCreated[c]));
        }
    }

    static String time(long epochMs) {
        return Instant.ofEpochMilli(epochMs).toString();
    }

    private static String seconds(long startNanos) {
        return "%8.1f s".formatted((System.nanoTime() - startNanos) / 1e9);
    }

    /** CSV rows buffered and sent as one COPY per chunk, each chunk committed. */
    private static final class Csv {

        private final Connection connection;
        private final CopyManager copy;
        private final String sql;
        private final StringBuilder buffer = new StringBuilder(1 << 20);
        private int pending;
        long total;

        Csv(Connection connection, CopyManager copy, String sql) {
            this.connection = connection;
            this.copy = copy;
            this.sql = sql;
        }

        void row(Object... values) throws SQLException, IOException {
            for (int i = 0; i < values.length; i++) {
                if (i > 0) {
                    buffer.append(',');
                }
                Object value = values[i];
                if (value instanceof String text) {
                    buffer.append('"').append(text.replace("\"", "\"\"")).append('"');
                } else if (value != null) {
                    buffer.append(value);
                }
                // null stays an empty unquoted field, which CSV COPY reads as NULL.
            }
            buffer.append('\n');
            total++;
            if (++pending == CHUNK_ROWS) {
                flush();
            }
        }

        void flush() throws SQLException, IOException {
            if (pending == 0) {
                return;
            }
            copy.copyIn(sql, new StringReader(buffer.toString()));
            connection.commit();
            buffer.setLength(0);
            pending = 0;
        }
    }
}
