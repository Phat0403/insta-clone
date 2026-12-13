package dev.instaclone.common.test;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;

/**
 * Valkey started once per test JVM, for applications that use the cache; import with
 * {@code @ImportTestcontainers(SharedValkey.class)} next to {@link SharedPostgres}.
 */
public final class SharedValkey {

    @ServiceConnection(name = "redis")
    public static final GenericContainer<?> VALKEY =
            new GenericContainer<>(ContainerImages.VALKEY).withExposedPorts(6379);

    static {
        VALKEY.start();
    }

    private SharedValkey() {
    }
}
