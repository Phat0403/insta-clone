package dev.instaclone.common.test;

/** Image versions used by tests; keep in sync with deploy/compose.dev.yaml. */
public final class ContainerImages {

    public static final String POSTGRES = "postgres:18-alpine";
    public static final String VALKEY = "valkey/valkey:9.2-alpine";
    /** Official MinIO images are no longer published; community rebuild of the same server. */
    public static final String MINIO = "pgsty/minio:RELEASE.2026-08-04T00-00-00Z";

    private ContainerImages() {
    }
}
