package dev.instaclone.api;

import dev.instaclone.common.test.SharedPostgres;
import dev.instaclone.common.test.SharedValkey;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;

/** Base for API integration tests: real HTTP ports, shared Postgres + Valkey containers. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.server.port=0")
@ImportTestcontainers({SharedPostgres.class, SharedValkey.class})
public abstract class ApiIntegrationTest {

    @LocalServerPort
    protected int port;

    @LocalManagementPort
    protected int managementPort;

    protected String url(String path) {
        return "http://localhost:" + port + path;
    }

    protected String managementUrl(String path) {
        return "http://localhost:" + managementPort + path;
    }
}
