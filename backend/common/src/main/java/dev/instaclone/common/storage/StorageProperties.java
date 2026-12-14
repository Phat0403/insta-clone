package dev.instaclone.common.storage;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * S3-compatible object storage. {@code endpoint} is how the applications reach storage;
 * {@code publicEndpoint} is how browsers reach it, and is the host presigned upload URLs are
 * signed for. Locally they differ inside Docker ({@code http://minio:9000} vs
 * {@code http://localhost:19000}); with R2 both are the R2 S3 endpoint.
 */
@ConfigurationProperties("app.storage")
public record StorageProperties(
        URI endpoint,
        URI publicEndpoint,
        String region,
        String bucket,
        String accessKey,
        String secretKey,
        boolean pathStyle) {

    public StorageProperties {
        if (endpoint == null || bucket == null || bucket.isBlank() || accessKey == null || secretKey == null) {
            throw new IllegalStateException("app.storage.endpoint, bucket, access-key and secret-key must be set");
        }
        publicEndpoint = publicEndpoint == null ? endpoint : publicEndpoint;
        region = region == null || region.isBlank() ? "us-east-1" : region;
    }
}
