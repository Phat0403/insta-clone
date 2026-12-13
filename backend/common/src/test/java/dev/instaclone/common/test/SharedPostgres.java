package dev.instaclone.common.test;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Postgres started once per test JVM and shared by every integration test that uses
 * {@code @ImportTestcontainers(SharedPostgres.class)}. Tests that break a dependency on purpose
 * (pause, stop) must use their own container instead.
 */
public final class SharedPostgres {

    @ServiceConnection
    public static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(ContainerImages.POSTGRES);

    static {
        POSTGRES.start();
    }

    private SharedPostgres() {
    }
}
