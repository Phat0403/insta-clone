package dev.instaclone.api.datagen;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.common.test.SharedPostgres;
import dev.instaclone.common.test.SharedValkey;
import dev.instaclone.datagen.Datagen;
import dev.instaclone.datagen.DatasetParams;
import dev.instaclone.datagen.Manifest;
import dev.instaclone.datagen.Safeguards;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The api on its own database (the shared one has real test users, which the generator refuses),
 * filled by the synthetic data generator: a manifest user logs in with the synthetic password and
 * their posts' images load from object storage.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        // Other tests share the Valkey container and use up the login limit for 127.0.0.1.
        "app.rate-limit.rules.login-ip.limit=100000",
        "app.rate-limit.rules.login-id-fail.limit=100000"})
@ImportTestcontainers(SharedValkey.class)
class SyntheticDataLoginIT {

    static final String DATABASE = "synthetic_login";
    static final String PASSWORD = "synthetic password";
    static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection admin = DriverManager.getConnection(SharedPostgres.POSTGRES.getJdbcUrl(),
                SharedPostgres.POSTGRES.getUsername(), SharedPostgres.POSTGRES.getPassword());
                Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + DATABASE);
            statement.execute("CREATE DATABASE " + DATABASE);
        }
        registry.add("spring.datasource.url", SyntheticDataLoginIT::url);
        registry.add("spring.datasource.username", SharedPostgres.POSTGRES::getUsername);
        registry.add("spring.datasource.password", SharedPostgres.POSTGRES::getPassword);
        SharedMinio.register(registry);
    }

    static String url() {
        return SharedPostgres.POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
    }

    @LocalServerPort
    int port;

    @Autowired
    DataSource dataSource;

    @Test
    void aSyntheticUserLogsInWithTheSyntheticPasswordAndTheirImagesLoad() throws Exception {
        Safeguards.Target target = Safeguards.Target.of(url());
        Manifest manifest;
        try (S3Client s3 = SharedMinio.client()) {
            manifest = new Datagen(dataSource, target, new Safeguards("", List.of()), s3, SharedMinio.BUCKET,
                    new PrintStream(PrintStream.nullOutputStream()))
                    .generate(new DatasetParams(3, 200, 1_000, 10, 1, 30, DatasetParams.DEFAULT_ANCHOR, PASSWORD),
                            target.toString());
        }
        Manifest.UserRef user = manifest.celebrities().getFirst();

        HttpResponse<String> login = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/auth/login")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(
                        Map.of("identifier", user.email(), "password", PASSWORD))))
                .build());
        assertThat(login.statusCode()).isEqualTo(200);
        String token = JSON.readTree(login.body()).get("accessToken").asString();

        JsonNode grid = get("/api/v1/users/" + user.username() + "/posts", token);
        String postId = grid.get("items").get(0).get("id").asString();
        JsonNode post = get("/api/v1/posts/" + postId, token);
        assertThat(post.get("author").get("username").asString()).isEqualTo(user.username());
        String imageUrl = post.get("media").get(0).get("url").asString();
        assertThat(imageUrl).contains("/originals/pool/");

        HttpResponse<byte[]> image;
        try (HttpClient client = HttpClient.newHttpClient()) {
            image = client.send(HttpRequest.newBuilder(URI.create(imageUrl)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        }
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).hasValue("image/jpeg");
        assertThat(image.body()).startsWith((byte) 0xFF, (byte) 0xD8);
    }

    private JsonNode get(String path, String token) {
        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + token)
                .build());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
