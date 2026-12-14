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

    /** Public URL of a stored image: always built from the row's {@code object_key}. */
    public String publicUrl(String objectKey) {
        return publicBaseUrl + "/" + objectKey;
    }

    /** Public URL, or null when there is no image (e.g. no avatar). */
    public String publicUrlOrNull(String objectKey) {
        return objectKey == null ? null : publicUrl(objectKey);
    }
}
