package dev.instaclone.api.health;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.ContainerImages;
import dev.instaclone.common.test.DockerControl;
import dev.instaclone.common.test.Http;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Uses its own containers because it takes them down on purpose. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "app.health.check-timeout=2s"})
@Testcontainers
class HealthEndpointIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(ContainerImages.POSTGRES);

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> VALKEY = new GenericContainer<>(ContainerImages.VALKEY).withExposedPorts(6379);

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration RECOVERY = Duration.ofSeconds(30);

    @LocalServerPort
    int port;

    @AfterEach
    void restoreDependencies() {
        for (GenericContainer<?> container : new GenericContainer<?>[] {POSTGRES, VALKEY}) {
            if (container.getDockerClient().inspectContainerCmd(container.getContainerId()).exec()
                    .getState().getPaused()) {
                DockerControl.unpause(container);
            }
        }
        Http.awaitGet(healthUrl(), r -> r.statusCode() == 200, RECOVERY);
    }

    @Test
    void healthyApiReportsUpWithVersion() {
        HttpResponse<String> response = Http.get(healthUrl());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("status").asString()).isEqualTo("UP");
        assertThat(body.get("version").asString()).isNotBlank();
        assertThat(body.get("components").get("database").asString()).isEqualTo("UP");
        assertThat(body.get("components").get("cache").asString()).isEqualTo("UP");
    }

    @Test
    void databaseOutageReportsDownWithoutLeakingDetailsThenRecovers() {
        DockerControl.pause(POSTGRES);

        HttpResponse<String> down = Http.get(healthUrl());

        assertThat(down.statusCode()).isEqualTo(503);
        JsonNode body = JSON.readTree(down.body());
        assertThat(body.get("status").asString()).isEqualTo("DOWN");
        assertThat(body.get("components").get("database").asString()).isEqualTo("DOWN");
        assertNoInternals(down.body());

        DockerControl.unpause(POSTGRES);

        HttpResponse<String> recovered = Http.awaitGet(healthUrl(), r -> r.statusCode() == 200, RECOVERY);
        assertThat(recovered.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(recovered.body()).get("status").asString()).isEqualTo("UP");
    }

    @Test
    void cacheOutageReportsDown() {
        DockerControl.pause(VALKEY);

        HttpResponse<String> down = Http.get(healthUrl());

        assertThat(down.statusCode()).isEqualTo(503);
        JsonNode body = JSON.readTree(down.body());
        assertThat(body.get("components").get("cache").asString()).isEqualTo("DOWN");
        assertThat(body.get("components").get("database").asString()).isEqualTo("UP");
        assertNoInternals(down.body());
    }

    private static void assertNoInternals(String body) {
        assertThat(body)
                .doesNotContainIgnoringCase("localhost")
                .doesNotContain(POSTGRES.getHost() + ":")
                .doesNotContain(String.valueOf(POSTGRES.getFirstMappedPort()))
                .doesNotContain(String.valueOf(VALKEY.getFirstMappedPort()))
                .doesNotContainIgnoringCase("exception")
                .doesNotContainIgnoringCase("jdbc")
                .doesNotContain(POSTGRES.getPassword());
        assertThat(JSON.readTree(body).propertyNames()).containsExactlyInAnyOrder("status", "version", "components");
    }

    private String healthUrl() {
        return "http://localhost:" + port + "/api/v1/health";
    }
}
