package dev.instaclone.api.health;

import dev.instaclone.common.health.DatabaseHealthIndicator;
import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextSnapshotFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public health: overall status, build version and per-dependency UP/DOWN. Uses the same
 * indicators as the readiness group, but exposes no details (hosts, errors) to the internet.
 */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirements
public class HealthController {

    private static final String DEV_VERSION = "dev";

    private final HealthIndicator database;
    private final HealthIndicator cache;
    private final String version;
    // In the request's trace context: the probes' spans are children of the request span.
    private final ExecutorService probes = ContextExecutorService.wrap(
            Executors.newVirtualThreadPerTaskExecutor(), ContextSnapshotFactory.builder().build());

    public HealthController(DatabaseHealthIndicator database, CacheHealthIndicator cache,
            ObjectProvider<BuildProperties> buildProperties) {
        this.database = database;
        this.cache = cache;
        BuildProperties build = buildProperties.getIfAvailable();
        String revision = build == null ? null : build.get("revision");
        this.version = revision == null || revision.isBlank() ? DEV_VERSION : revision;
    }

    @GetMapping(path = "/health", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "API health", description = "UP with HTTP 200 when the database and cache are reachable, otherwise DOWN with HTTP 503.")
    @ApiResponse(responseCode = "200", description = "API is ready")
    @ApiResponse(responseCode = "503", description = "A dependency is unreachable",
            content = @Content(schema = @Schema(implementation = HealthResponse.class)))
    public ResponseEntity<HealthResponse> health() {
        CompletableFuture<HealthState> db = CompletableFuture.supplyAsync(() -> stateOf(database), probes);
        CompletableFuture<HealthState> redis = CompletableFuture.supplyAsync(() -> stateOf(cache), probes);
        HealthResponse.Components components = new HealthResponse.Components(db.join(), redis.join());
        HealthState overall = components.database() == HealthState.UP && components.cache() == HealthState.UP
                ? HealthState.UP
                : HealthState.DOWN;
        HttpStatus status = overall == HealthState.UP ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(new HealthResponse(overall, version, components));
    }

    private static HealthState stateOf(HealthIndicator indicator) {
        return Status.UP.equals(indicator.health().getStatus()) ? HealthState.UP : HealthState.DOWN;
    }
}
