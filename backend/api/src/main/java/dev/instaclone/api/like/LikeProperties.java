package dev.instaclone.api.like;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code buffered}: like-count changes go to a Valkey buffer the worker applies every few seconds
 * (default). {@code false} updates {@code posts.like_count} in the like transaction, the rollback.
 */
@ConfigurationProperties("app.likes")
public record LikeProperties(Boolean buffered) {

    public LikeProperties {
        buffered = buffered == null || buffered;
    }
}
