package dev.instaclone.common.test;

import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;

/** Shared MinIO, started on first use only (object storage is first used by media upload). */
public final class MinioContainers {

    public static final MinIOContainer MINIO = new MinIOContainer(
            DockerImageName.parse(ContainerImages.MINIO).asCompatibleSubstituteFor("minio/minio"));

    static {
        MINIO.start();
    }

    private MinioContainers() {
    }
}
