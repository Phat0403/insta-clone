package dev.instaclone.worker;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.ContainerImages;
import dev.instaclone.common.test.DockerControl;
import dev.instaclone.common.test.Http;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Own database container because the test takes it down. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.health.check-timeout=2s")
@Testcontainers
class WorkerHealthIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(ContainerImages.POSTGRES);

    @LocalServerPort
    int port;

    @Test
    void readinessFollowsTheDatabase() {
        String readiness = "http://localhost:" + port + "/actuator/health/readiness";
        assertThat(Http.get(readiness).statusCode()).isEqualTo(200);

        DockerControl.pause(POSTGRES);
        try {
            var down = Http.get(readiness);
            assertThat(down.statusCode()).isEqualTo(503);
            assertThat(down.body()).contains("\"DOWN\"");
        } finally {
            DockerControl.unpause(POSTGRES);
        }

        assertThat(Http.awaitGet(readiness, r -> r.statusCode() == 200, Duration.ofSeconds(30)).statusCode())
                .isEqualTo(200);
    }
}
