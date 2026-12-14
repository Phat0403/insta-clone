package dev.instaclone.datagen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.common.test.SharedPostgres;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import software.amazon.awssdk.services.s3.S3Client;

class DatagenIT {

    static final String PASSWORD = "synthetic password";
    static final S3Client S3 = SharedMinio.client();
    static final AtomicInteger DATABASES = new AtomicInteger();
    /** Primary-key order of every generated table, for row-by-row comparison. */
    static final Map<String, String> TABLES = new LinkedHashMap<>();

    static {
        TABLES.put("users", "id");
        TABLES.put("follows", "follower_id, followee_id");
        TABLES.put("media", "id");
        TABLES.put("posts", "id");
        TABLES.put("post_media", "post_id, position");
        TABLES.put("post_likes", "post_id, user_id");
        TABLES.put("comments", "id");
    }

    @AfterAll
    static void closeClient() {
        S3.close();
    }

    static DatasetParams small(long seed) {
        return new DatasetParams(seed, 1_000, 10_000, 20, 2, 90, DatasetParams.DEFAULT_ANCHOR, PASSWORD);
    }

    @Test
    void generatesASmallDatasetPrintsCountsAndWritesAManifestThatMatches() throws Exception {
        Target db = freshDatabase();
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        Manifest manifest = db.datagen(new PrintStream(output, true, StandardCharsets.UTF_8))
                .generate(small(42), db.confirm());

        String printed = output.toString(StandardCharsets.UTF_8);
        for (String table : TABLES.keySet()) {
            assertThat(printed).containsPattern(table + "\\s+[\\d,]+ rows");
        }
        assertThat(db.count("users")).isEqualTo(1_000);
        assertThat(db.count("posts")).isBetween(9_500L, 10_500L);
        assertThat(manifest.rows()).containsEntry("users", 1_000L).containsEntry("posts", db.count("posts"));
        assertThat(manifest.buckets()).containsOnlyKeys("50");
        assertThat(manifest.buckets().get("50")).hasSizeGreaterThanOrEqualTo(25);
        for (Manifest.UserRef user : manifest.buckets().get("50")) {
            assertThat(db.number("SELECT following_count FROM users WHERE username = '" + user.username() + "'"))
                    .isEqualTo(50);
            assertThat(db.number("SELECT count(*) FROM follows f JOIN users u ON u.id = f.follower_id WHERE u.username = '"
                    + user.username() + "'")).isEqualTo(50);
        }
        assertThat(manifest.celebrities()).hasSize(2);
        assertThat(manifest.poolKeys()).hasSize(30).allMatch(MediaKeys::isShared);
        assertThat(db.datagen().verify(DatasetParams.DEFAULT_ANCHOR)).isZero();
    }

    @Test
    void theSameSeedReproducesEveryRowAndAnotherSeedChangesTheGraph() throws Exception {
        Target first = freshDatabase();
        Target second = freshDatabase();
        Target other = freshDatabase();
        first.datagen().generate(small(42), first.confirm());
        second.datagen().generate(small(42), second.confirm());
        other.datagen().generate(small(43), other.confirm());

        for (String table : TABLES.keySet()) {
            assertThat(second.digest(table)).as(table).isEqualTo(first.digest(table));
        }
        assertThat(other.digest("follows")).isNotEqualTo(first.digest("follows"));
        assertThat(other.count("users")).isEqualTo(1_000);
        assertThat(other.count("posts")).isBetween(9_500L, 10_500L);
    }

    @Test
    void fastIndexesLoadTheSameDataAndRestoreEveryIndex() throws Exception {
        Target plain = freshDatabase();
        Target fast = freshDatabase();
        plain.datagen().generate(small(9), plain.confirm());
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        fast.datagen(new PrintStream(output, true, StandardCharsets.UTF_8)).generate(small(9), fast.confirm(), true);

        String indexes = "SELECT string_agg(indexdef, E'\\n' ORDER BY indexname) FROM pg_indexes WHERE schemaname = 'public'";
        assertThat(fast.text(indexes)).isEqualTo(plain.text(indexes)).contains("ix_follows_followee_created");
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("fast-indexes: dropping").containsPattern("indexes\\s+\\d+ indexes");
        for (String table : TABLES.keySet()) {
            assertThat(fast.digest(table)).as(table).isEqualTo(plain.digest(table));
        }
        assertThat(fast.datagen().verify(DatasetParams.DEFAULT_ANCHOR)).isZero();
    }

    @Test
    void verifyReportsACorruptedCounter() throws Exception {
        Target db = freshDatabase();
        db.datagen().generate(small(7), db.confirm());
        String victim = db.text("SELECT username FROM users ORDER BY id OFFSET 10 LIMIT 1");
        db.execute("UPDATE users SET follower_count = follower_count + 1 WHERE username = '" + victim + "'");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        int failed = db.datagen(new PrintStream(output, true, StandardCharsets.UTF_8)).verify(DatasetParams.DEFAULT_ANCHOR);

        assertThat(failed).isEqualTo(1);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("FAIL  users.follower_count: 1 mismatches")
                .contains("username=" + victim);
    }

    @Test
    void resetThenGenerateEqualsAFreshRun() throws Exception {
        Target reused = freshDatabase();
        Target fresh = freshDatabase();
        reused.datagen().generate(small(5), reused.confirm());
        fresh.datagen().generate(small(42), fresh.confirm());

        reused.datagen().reset(reused.confirm());
        assertThat(reused.count("users")).isZero();
        reused.datagen().generate(small(42), reused.confirm());

        for (String table : TABLES.keySet()) {
            assertThat(reused.digest(table)).as(table).isEqualTo(fresh.digest(table));
        }
    }

    @Test
    void refusalsChangeNothingInTheDatabaseOrTheBucket() throws Exception {
        Target empty = freshDatabase();
        Target withRealUser = freshDatabase();
        withRealUser.datagen().generate(small(1), withRealUser.confirm());
        withRealUser.execute("INSERT INTO users (id, username, email, password_hash, created_at, updated_at) "
                + "VALUES (1, 'real_person', 'real@example.com', 'x', now(), now())");
        long poolObjects = poolObjects();
        long usersBefore = withRealUser.count("users");

        assertThatThrownBy(() -> empty.datagen("production", List.of()).generate(small(1), empty.confirm()))
                .isInstanceOf(DatagenException.class).hasMessageContaining("production");
        assertThatThrownBy(() -> empty.datagen("", List.of("localhost", empty.host)).generate(small(1), empty.confirm()))
                .isInstanceOf(DatagenException.class).hasMessageContaining("production host");
        assertThatThrownBy(() -> empty.datagen().generate(small(1), empty.host + "/other"))
                .isInstanceOf(DatagenException.class).hasMessageContaining("--confirm-target");
        assertThat(empty.number("SELECT count(*) FROM pg_tables WHERE schemaname = 'public'")).isZero();

        assertThatThrownBy(() -> withRealUser.datagen().generate(small(2), withRealUser.confirm()))
                .isInstanceOf(DatagenException.class).hasMessageContaining("real user");
        assertThatThrownBy(() -> withRealUser.datagen().reset(withRealUser.confirm()))
                .isInstanceOf(DatagenException.class).hasMessageContaining("real user");
        assertThat(withRealUser.count("users")).isEqualTo(usersBefore);
        assertThat(poolObjects()).isEqualTo(poolObjects);

        withRealUser.execute("DELETE FROM users WHERE id = 1");
        assertThatThrownBy(() -> withRealUser.datagen().generate(small(2), withRealUser.confirm()))
                .isInstanceOf(DatagenException.class).hasMessageContaining("run 'reset' first");
    }

    @Test
    void thePoolIsUploadedOnce() throws Exception {
        Target first = freshDatabase();
        Target second = freshDatabase();

        first.datagen().generate(small(11), first.confirm());
        second.datagen().generate(small(12), second.confirm());

        assertThat(poolObjects()).isEqualTo(ImagePool.describe().size()).isEqualTo(30);
        String key = first.text("SELECT object_key FROM media LIMIT 1");
        byte[] image = S3.getObjectAsBytes(r -> r.bucket(SharedMinio.BUCKET).key(key)).asByteArray();
        assertThat(image).startsWith(0xFF, 0xD8);
    }

    private static long poolObjects() {
        return S3.listObjectsV2Paginator(r -> r.bucket(SharedMinio.BUCKET).prefix(MediaKeys.POOL_PREFIX)).contents()
                .stream().count();
    }

    private static Target freshDatabase() throws SQLException {
        String name = "datagen_" + DATABASES.incrementAndGet();
        try (Connection admin = DriverManager.getConnection(SharedPostgres.POSTGRES.getJdbcUrl(),
                SharedPostgres.POSTGRES.getUsername(), SharedPostgres.POSTGRES.getPassword());
                Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + name);
            statement.execute("CREATE DATABASE " + name);
        }
        String url = SharedPostgres.POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
        return new Target(url);
    }

    /** One fresh database and helpers to run the generator against it and inspect it. */
    static final class Target {

        final String url;
        final String host;
        final PGSimpleDataSource dataSource = new PGSimpleDataSource();

        Target(String url) {
            this.url = url;
            this.host = Safeguards.Target.of(url).host();
            dataSource.setUrl(url);
            dataSource.setUser(SharedPostgres.POSTGRES.getUsername());
            dataSource.setPassword(SharedPostgres.POSTGRES.getPassword());
        }

        String confirm() {
            return Safeguards.Target.of(url).toString();
        }

        Datagen datagen() {
            return datagen("", List.of());
        }

        Datagen datagen(PrintStream out) {
            return new Datagen(dataSource, Safeguards.Target.of(url), new Safeguards("", List.of()), S3,
                    SharedMinio.BUCKET, out);
        }

        Datagen datagen(String environment, List<String> forbiddenHosts) {
            return new Datagen(dataSource, Safeguards.Target.of(url), new Safeguards(environment, forbiddenHosts), S3,
                    SharedMinio.BUCKET, new PrintStream(PrintStream.nullOutputStream()));
        }

        long count(String table) throws SQLException {
            return number("SELECT count(*) FROM " + table);
        }

        String digest(String table) throws SQLException {
            return text("SELECT md5(string_agg(t::text, E'\\n' ORDER BY " + TABLES.get(table) + ")) FROM " + table + " t");
        }

        long number(String sql) throws SQLException {
            return Long.parseLong(text(sql));
        }

        String text(String sql) throws SQLException {
            try (Connection connection = dataSource.getConnection();
                    Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery(sql)) {
                rows.next();
                return rows.getString(1);
            }
        }

        void execute(String sql) throws SQLException {
            try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }
    }
}
