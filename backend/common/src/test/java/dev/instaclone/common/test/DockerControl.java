package dev.instaclone.common.test;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/**
 * Makes a dependency unreachable without changing its mapped port: a paused container accepts no
 * traffic, and unpausing restores it exactly, which is what outage/recovery tests need.
 */
public final class DockerControl {

    private DockerControl() {
    }

    public static void pause(GenericContainer<?> container) {
        DockerClientFactory.instance().client().pauseContainerCmd(container.getContainerId()).exec();
    }

    public static void unpause(GenericContainer<?> container) {
        DockerClientFactory.instance().client().unpauseContainerCmd(container.getContainerId()).exec();
    }
}
