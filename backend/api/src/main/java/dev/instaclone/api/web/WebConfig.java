package dev.instaclone.api.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** CORS lives in {@code SecurityConfig} so preflight requests are answered before authentication. */
@Configuration(proxyBeanMethods = false)
public class WebConfig {

    static final String BEARER_AUTH = "bearerAuth";

    /**
     * Fixed metadata and a relative server URL keep the committed OpenAPI snapshot deterministic.
     * Every operation requires a bearer token unless it declares an empty {@code @SecurityRequirements}.
     */
    @Bean
    public OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info().title("insta-clone API").version("v1"))
                .servers(List.of(new Server().url("/")))
                .components(new Components().addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    }

    /**
     * A property typed as another schema and marked {@code @Schema(nullable = true)} comes out as
     * {@code {"type": "null", "$ref": ...}}, which generators read as the referenced type alone. This
     * rewrites it to {@code anyOf: [{$ref}, {type: null}]}, so clients see {@code X | null}.
     */
    @Bean
    public OpenApiCustomizer nullableReferences() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            for (Schema<?> schema : openApi.getComponents().getSchemas().values()) {
                Map<String, Schema> properties = schema.getProperties();
                if (properties == null) {
                    continue;
                }
                properties.replaceAll((name, property) -> {
                    boolean nullable = Boolean.TRUE.equals(property.getNullable())
                            || (property.getTypes() != null && property.getTypes().contains("null"));
                    if (property.get$ref() == null || !nullable) {
                        return property;
                    }
                    return new Schema<>()
                            .anyOf(List.of(new Schema<>().$ref(property.get$ref()), new Schema<>().types(Set.of("null"))))
                            .description(property.getDescription());
                });
            }
        };
    }
}
