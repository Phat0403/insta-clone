package dev.instaclone.common.storage;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * S3-compatible object storage. {@code endpoint} is how the applications reach storage;
 * {@code publicEndpoint} is how browsers reach it, and is the host presigned upload URLs are
 * signed for. Locally they differ inside Docker ({@code http://minio:9000} vs
 * {@code http://localhost:19000}); with R2 both are the R2 S3 endpoint.
 *
 * <p>{@code bucket} is public (served through the CDN): avatars, images from before processing
 * existed, and processed outputs. {@code uploadsBucket} is private: post images as uploaded,
 * readable only by the applications until the worker has processed and deleted them.
 */
@ConfigurationProperties("app.storage")
public record StorageProperties(
        URI endpoint,
        URI publicEndpoint,
        String region,
        String bucket,
        String uploadsBucket,
        String accessKey,
        String secretKey,
        boolean pathStyle) {

    /** {@code media.original_bucket} values. */
    public static final String PUBLIC = "public";
    public static final String UPLOADS = "uploads";

    public StorageProperties {
        if (endpoint == null || bucket == null || bucket.isBlank() || uploadsBucket == null || uploadsBucket.isBlank()
                || accessKey == null || secretKey == null) {
            throw new IllegalStateException(
                    "app.storage.endpoint, bucket, uploads-bucket, access-key and secret-key must be set");
        }
        publicEndpoint = publicEndpoint == null ? endpoint : publicEndpoint;
        region = region == null || region.isBlank() ? "us-east-1" : region;
    }

    /** The bucket name for a {@code media.original_bucket} value. */
    public String bucketFor(String location) {
        return switch (location) {
            case PUBLIC -> bucket;
            case UPLOADS -> uploadsBucket;
            default -> throw new IllegalArgumentException("Unknown bucket location " + location);
        };
    }
}
