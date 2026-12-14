package dev.instaclone.api.media;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Upload rules and where uploaded images are served from. {@code publicBaseUrl} is the CDN origin
 * in the cloud ({@code https://img.<domain>}) and the bucket URL locally.
 */
@ConfigurationProperties("app.media")
public record MediaProperties(String publicBaseUrl, Duration uploadUrlTtl, long maxSizeBytes, List<String> allowedTypes) {

    public MediaProperties {
        if (publicBaseUrl == null || publicBaseUrl.isBlank()) {
            throw new IllegalStateException("app.media.public-base-url must be set");
        }
        publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
        allowedTypes = List.copyOf(allowedTypes);
    }

    /** Public URL of an uploaded original. Keys contain only the opaque media id. */
    public String publicUrl(long mediaId) {
        return publicBaseUrl + "/" + MediaKeys.original(mediaId);
    }
}
