package dev.instaclone.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.ContainerImages;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the packaged API jar the way the deployment does: {@code cloud,migrate} applies the
 * migrations and exits, {@code cloud} serves without migrating. Each test uses a fresh database in
 * its own Postgres container.
 */
@Testcontainers
class MigrateModeIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(ContainerImages.POSTGRES);

    private static final Path JAR = Path.of("target", "api.jar");
    private static final Path LOGS = Path.of("target", "migrate-mode-it");
    private static final Duration PROCESS_TIMEOUT = Duration.ofSeconds(120);

    @TempDir
    Path extraMigrations;

    @BeforeAll
    static void jarIsPackaged() throws IOException {
        assertThat(JAR).as("run through Maven verify, which packages the jar first").isRegularFile();
        Files.createDirectories(LOGS);
    }

    @Test
    void migrateAppliesEveryMigrationAndExitsZero() throws Exception {
        String database = createDatabase();

        Run run = runToCompletion("migrate-ok", database, "cloud,migrate", null);

        assertThat(run.exitCode()).as(run.logTail()).isZero();
        JdbcTemplate jdbc = jdbc(database);
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isEqualTo(migrationCount());
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where not success", Integer.class))
                .isZero();
        assertThat(tables(jdbc)).contains("users", "posts", "jobs");
    }

    @Test
    void brokenMigrationExitsNonZeroAndLeavesTheSchemaUnchanged() throws Exception {
        String database = createDatabase();
        assertThat(runToCompletion("migrate-baseline", database, "cloud,migrate", null).exitCode()).isZero();
        JdbcTemplate jdbc = jdbc(database);
        List<String> tablesBefore = tables(jdbc);
        Integer historyBefore = jdbc.queryForObject("select count(*) from flyway_schema_history", Integer.class);
        Files.writeString(extraMigrations.resolve("V9000__broken.sql"), """
                create table broken_probe (id bigint primary key);
                alter table no_such_table add column note text;
                """);

        Run run = runToCompletion("migrate-broken", database, "cloud,migrate", extraMigrations);

        assertThat(run.exitCode()).as(run.logTail()).isNotZero();
        assertThat(tables(jdbc)).isEqualTo(tablesBefore).doesNotContain("broken_probe");
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isEqualTo(historyBefore);
    }

    @Test
    void cloudProfileServesWithoutApplyingPendingMigrations() throws Exception {
        String database = createDatabase();
        assertThat(runToCompletion("cloud-baseline", database, "cloud,migrate", null).exitCode()).isZero();
        Files.writeString(extraMigrations.resolve("V9001__pending.sql"), "create table pending_probe (id bigint);\n");
        int managementPort = freePort();

        Process api = start("cloud-serve", database, "cloud", extraMigrations,
                Map.of("SERVER_PORT", String.valueOf(freePort()), "MANAGEMENT_SERVER_PORT", String.valueOf(managementPort)));
        try {
            awaitLive(api, managementPort, "cloud-serve");

            JdbcTemplate jdbc = jdbc(database);
            assertThat(tables(jdbc)).doesNotContain("pending_probe");
            assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where version = '9001'",
                    Integer.class)).isZero();
        } finally {
            api.destroy();
            if (!api.waitFor(30, TimeUnit.SECONDS)) {
                api.destroyForcibly();
            }
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    private record Run(int exitCode, Path log) {

        String logTail() {
            return MigrateModeIT.logTail(log);
        }
    }

    private Run runToCompletion(String name, String database, String profiles, Path extraLocation) throws Exception {
        Process process = start(name, database, profiles, extraLocation, Map.of());
        if (!process.waitFor(PROCESS_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError(name + " did not exit within " + PROCESS_TIMEOUT + "\n" + logTail(log(name)));
        }
        return new Run(process.exitValue(), log(name));
    }

    /** Starts the jar with the environment the deploy scripts provide (dummy storage and secrets). */
    private Process start(String name, String database, String profiles, Path extraLocation, Map<String, String> extraEnv)
            throws IOException {
        String java = ProcessHandle.current().info().command().orElse("java");
        ProcessBuilder builder = new ProcessBuilder(java, "-jar", JAR.toAbsolutePath().toString())
                .redirectErrorStream(true)
                .redirectOutput(log(name).toFile());
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("SPRING_") || key.startsWith("APP_") || key.startsWith("AUTH_")
                || key.startsWith("DB_") || key.startsWith("R2_") || key.startsWith("MEDIA_"));
        Map<String, String> deployed = new HashMap<>(Map.of(
                "SPRING_PROFILES_ACTIVE", profiles,
                "DB_HOST", POSTGRES.getHost(),
                "DB_PORT", String.valueOf(POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                "DB_NAME", database,
                "DB_USER", POSTGRES.getUsername(),
                "DB_PASSWORD", POSTGRES.getPassword(),
                "R2_ACCESS_KEY_ID", "test-access-key",
                "R2_SECRET_ACCESS_KEY", "test-secret-key",
                "AUTH_JWT_SECRET", "migrate-mode-it-secret-at-least-32-bytes-long",
                "MEDIA_PUBLIC_BASE_URL", "https://img.example.test"));
        deployed.putAll(Map.of(
                "APP_STORAGE_ENDPOINT", "http://127.0.0.1:9",
                "APP_STORAGE_BUCKET", "media",
                "APP_STORAGE_UPLOADS_BUCKET", "uploads",
                "APP_WEB_ALLOWED_ORIGINS", "https://web.example.test",
                // Valkey is not needed to migrate or to come up live; nothing listens here.
                "REDIS_HOST", "127.0.0.1",
                "REDIS_PORT", "9"));
        if (extraLocation != null) {
            deployed.put("SPRING_FLYWAY_LOCATIONS", "classpath:db/migration,filesystem:" + extraLocation.toAbsolutePath());
        }
        env.putAll(deployed);
        env.putAll(extraEnv);
        return builder.start();
    }

    private static void awaitLive(Process api, int managementPort, String name) throws InterruptedException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        HttpRequest liveness = HttpRequest.newBuilder(
                URI.create("http://localhost:" + managementPort + "/actuator/health/liveness"))
                .timeout(Duration.ofSeconds(5)).GET().build();
        long deadline = System.nanoTime() + PROCESS_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (!api.isAlive()) {
                throw new AssertionError("API exited with " + api.exitValue() + "\n" + logTail(log(name)));
            }
            try {
                if (client.send(liveness, HttpResponse.BodyHandlers.discarding()).statusCode() == 200) {
                    return;
                }
            } catch (ConnectException e) {
                // not listening yet
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            Thread.sleep(500);
        }
        throw new AssertionError("API not live within " + PROCESS_TIMEOUT + "\n" + logTail(log(name)));
    }

    private static String createDatabase() throws SQLException {
        String name = "m" + Long.toHexString(ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE);
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            connection.createStatement().execute("create database " + name);
        }
        return name;
    }

    private static JdbcTemplate jdbc(String database) {
        String url = "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + database;
        return new JdbcTemplate(new SingleConnectionDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword(), true));
    }

    private static List<String> tables(JdbcTemplate jdbc) {
        return jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public' order by table_name",
                String.class);
    }

    /** Versioned migrations shipped in the jar (the same files are on the test classpath). */
    private static int migrationCount() throws Exception {
        Path directory = Path.of(MigrateModeIT.class.getClassLoader().getResource("db/migration").toURI());
        try (Stream<Path> files = Files.list(directory)) {
            return (int) files.filter(file -> file.getFileName().toString().matches("V\\d+__.+\\.sql")).count();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static Path log(String name) {
        return LOGS.resolve(name + ".log");
    }

    private static String logTail(Path log) {
        try {
            List<String> lines = Files.exists(log) ? Files.readAllLines(log) : new ArrayList<>();
            return String.join("\n", lines.subList(Math.max(0, lines.size() - 60), lines.size()));
        } catch (IOException e) {
            return "(log unreadable: " + e + ")";
        }
    }
}
