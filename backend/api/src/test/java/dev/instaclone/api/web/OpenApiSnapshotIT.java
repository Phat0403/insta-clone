package dev.instaclone.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.test.Http;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The committed docs/api/openapi.json must match what the API publishes; the web app generates
 * its types from it. To accept an intended API change, run from backend/:
 * {@code ./mvnw -pl api -am verify -Dit.test=OpenApiSnapshotIT -Dfailsafe.failIfNoSpecifiedTests=false
 * -Dsurefire.failIfNoSpecifiedTests=false -Dopenapi.update=true}, then {@code npm run gen:api} in web/.
 */
class OpenApiSnapshotIT extends ApiIntegrationTest {

    private static final Path SNAPSHOT = Path.of("..", "..", "docs", "api", "openapi.json");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    @Test
    void publishedContractMatchesSnapshot() throws IOException {
        var response = Http.get(url("/v3/api-docs"));
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode published = JSON.readTree(response.body());

        if (Boolean.getBoolean("openapi.update")) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, JSON.writeValueAsString(published) + "\n");
        }

        assertThat(Files.exists(SNAPSHOT))
                .as("Missing %s; generate it with -Dopenapi.update=true", SNAPSHOT.normalize())
                .isTrue();
        JsonNode committed = JSON.readTree(Files.readString(SNAPSHOT));
        assertThat(published)
                .as("API contract changed. If intended, regenerate with -Dopenapi.update=true and run `npm run gen:api` in web/")
                .isEqualTo(committed);
    }
}
