package dev.instaclone.api.web;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Browser-facing settings; {@code allowedOrigins} are the web app origins allowed by CORS. */
@ConfigurationProperties("app.web")
public record WebProperties(List<String> allowedOrigins) {

    public WebProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
