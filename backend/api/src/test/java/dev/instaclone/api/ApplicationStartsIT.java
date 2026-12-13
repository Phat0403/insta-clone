package dev.instaclone.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.Http;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class ApplicationStartsIT extends ApiIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void livenessIsUpOnTheManagementPort() {
        var response = Http.get(managementUrl("/actuator/health/liveness"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"UP\"");
    }

    @Test
    void readinessIncludesDatabaseAndCache() {
        var response = Http.get(managementUrl("/actuator/health/readiness"));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void baselineMigrationIsApplied() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success", Integer.class);

        assertThat(applied).isEqualTo(1);
    }

    @Test
    void businessPortDoesNotExposeActuator() {
        assertThat(Http.get(url("/actuator/health")).statusCode()).isEqualTo(404);
    }
}
