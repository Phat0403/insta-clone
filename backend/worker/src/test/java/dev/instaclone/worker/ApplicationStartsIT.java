package dev.instaclone.worker;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(SharedPostgres.class)
class ApplicationStartsIT {

    @LocalServerPort
    int port;

    @Test
    void livenessIsUp() {
        var response = Http.get("http://localhost:" + port + "/actuator/health/liveness");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"UP\"");
    }

    @Test
    void reportsItsBuildVersion() {
        var response = Http.get("http://localhost:" + port + "/actuator/info");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"revision\"");
    }
}
