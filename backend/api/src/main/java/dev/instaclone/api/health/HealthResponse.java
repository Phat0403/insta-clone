package dev.instaclone.api.health;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"status", "version", "components"})
public record HealthResponse(HealthState status, String version, Components components) {

    @Schema(name = "HealthComponents", requiredProperties = {"database", "cache"})
    public record Components(HealthState database, HealthState cache) {
    }
}
