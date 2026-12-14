package dev.instaclone.common.test;

import java.net.URI;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * One MinIO per test JVM with the buckets set up like deploy/compose.dev.yaml: in the public
 * bucket {@code originals/} and {@code m/} are publicly readable; the uploads bucket is private.
 * Register it with {@code @DynamicPropertySource}: {@code SharedMinio.register(registry)}.
 */
public final class SharedMinio {

    public static final String BUCKET = "test-media";
    public static final String UPLOADS_BUCKET = "test-uploads";

    public static final MinIOContainer MINIO = new MinIOContainer(
            DockerImageName.parse(ContainerImages.MINIO).asCompatibleSubstituteFor("minio/minio"));

    static {
        MINIO.start();
        try (S3Client s3 = client()) {
            s3.createBucket(request -> request.bucket(BUCKET));
            s3.createBucket(request -> request.bucket(UPLOADS_BUCKET));
            s3.putBucketPolicy(request -> request.bucket(BUCKET).policy("""
                    {"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"AWS":["*"]},
                     "Action":["s3:GetObject"],"Resource":["arn:aws:s3:::%1$s/originals/*","arn:aws:s3:::%1$s/m/*"]}]}"""
                    .formatted(BUCKET)));
        }
    }

    private SharedMinio() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("app.storage.endpoint", MINIO::getS3URL);
        registry.add("app.storage.public-endpoint", MINIO::getS3URL);
        registry.add("app.storage.region", () -> "us-east-1");
        registry.add("app.storage.bucket", () -> BUCKET);
        registry.add("app.storage.uploads-bucket", () -> UPLOADS_BUCKET);
        registry.add("app.storage.access-key", MINIO::getUserName);
        registry.add("app.storage.secret-key", MINIO::getPassword);
        registry.add("app.storage.path-style", () -> "true");
        registry.add("app.media.public-base-url", () -> MINIO.getS3URL() + "/" + BUCKET);
    }

    /** An admin client for arranging and inspecting test state. */
    public static S3Client client() {
        return S3Client.builder()
                .endpointOverride(URI.create(MINIO.getS3URL()))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(MINIO.getUserName(), MINIO.getPassword())))
                .build();
    }
}
