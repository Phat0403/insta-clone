package dev.instaclone.datagen;

import java.io.IOException;
import java.io.PrintStream;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import software.amazon.awssdk.services.s3.S3Client;

/** generate, verify and reset, usable from the CLI and from tests. */
public final class Datagen {

    private final DataSource dataSource;
    private final Safeguards.Target target;
    private final Safeguards safeguards;
    private final S3Client s3;
    private final String bucket;
    private final PrintStream out;

    public Datagen(DataSource dataSource, Safeguards.Target target, Safeguards safeguards, S3Client s3, String bucket,
            PrintStream out) {
        this.dataSource = dataSource;
        this.target = target;
        this.safeguards = safeguards;
        this.s3 = s3;
        this.bucket = bucket;
        this.out = out;
    }

    /**
     * Every safeguard first; then migrations (the api's scripts), the image pool upload, and the
     * load. Nothing is written, in the database or in storage, unless all checks pass.
     */
    public Manifest generate(DatasetParams params, String confirmTarget) throws SQLException, IOException {
        return generate(params, confirmTarget, false);
    }

    /** As {@link #generate(DatasetParams, String)}; {@code fastIndexes}: see {@link DatasetWriter}. */
    public Manifest generate(DatasetParams params, String confirmTarget, boolean fastIndexes)
            throws SQLException, IOException {
        long start = System.nanoTime();
        safeguards.beforeConnecting(target, confirmTarget);
        boolean migrated;
        try (Connection connection = dataSource.getConnection()) {
            migrated = hasUsersTable(connection);
            if (migrated) {
                safeguards.onConnection(connection, true);
            }
        }
        Flyway.configure().dataSource(dataSource).locations("classpath:datagen/migration").load().migrate();
        if (!migrated) {
            try (Connection connection = dataSource.getConnection()) {
                safeguards.onConnection(connection, true);
            }
        }
        List<ImagePool.PoolImage> pool = new ImagePool(s3, bucket).upload();

        long buildStart = System.nanoTime();
        Dataset data = new DatasetBuilder(params).build();
        out.printf("%-11s %,13d users, %,d follows, %,d posts, %,d media, %,d likes, %,d comments %8.1f s%n",
                "generated", data.userCount(), data.followCount(), data.postTotal(), data.mediaTotal, data.likeTotal,
                data.commentTotal(), (System.nanoTime() - buildStart) / 1e9);
        Map<String, Long> rows = new DatasetWriter(dataSource, out, fastIndexes).write(data, pool);
        double seconds = (System.nanoTime() - start) / 1e9;
        out.printf("%-11s %8.1f s%n", "total", seconds);
        return Manifest.of(data, rows, pool, seconds);
    }

    public int verify(Instant anchor) throws SQLException {
        return new Verifier(dataSource, out).verify(anchor);
    }

    /** Deletes every generated row (the target holds only synthetic data). Pool images stay. */
    public void reset(String confirmTarget) throws SQLException {
        safeguards.beforeConnecting(target, confirmTarget);
        try (Connection connection = dataSource.getConnection()) {
            if (!hasUsersTable(connection)) {
                out.println("reset: nothing to do, the schema is empty");
                return;
            }
            safeguards.onConnection(connection, false);
            try (Statement statement = connection.createStatement()) {
                // Users cascade to follows, media, posts, post_media, likes, comments and refresh tokens.
                statement.execute("TRUNCATE users CASCADE");
            }
        }
        out.println("reset: all synthetic rows deleted");
    }

    private static boolean hasUsersTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT to_regclass('public.users') IS NOT NULL")) {
            rows.next();
            return rows.getBoolean(1);
        }
    }
}
