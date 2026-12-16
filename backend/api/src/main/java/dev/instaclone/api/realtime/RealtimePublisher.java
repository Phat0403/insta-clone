package dev.instaclone.api.realtime;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes realtime events to the users' Valkey channels ({@code rt:user:<id>}); every API
 * instance with a socket of that user is subscribed and forwards the frame. Inside a transaction
 * the event goes out after commit, so a client never hears of a row it cannot read yet, and a
 * rolled-back change is never announced. Publishing is best effort: clients re-fetch over REST
 * after every (re)connect, so a lost event only delays an update.
 */
@Component
public class RealtimePublisher {

    private static final Logger log = LoggerFactory.getLogger(RealtimePublisher.class);

    static final String CHANNEL_PREFIX = "rt:user:";

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Counter errors;

    public RealtimePublisher(StringRedisTemplate redis, JsonMapper json, MeterRegistry meters) {
        this.redis = redis;
        this.json = json;
        this.errors = Counter.builder("realtime.publish.errors")
                .description("Realtime events that could not be published to Valkey")
                .register(meters);
    }

    public static String channel(long userId) {
        return CHANNEL_PREFIX + userId;
    }

    /** Sends {@code event} to each user's channel, after the current transaction commits if there is one. */
    public void publish(Object event, long... userIds) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(event, userIds);
                }
            });
        } else {
            send(event, userIds);
        }
    }

    private void send(Object event, long... userIds) {
        String frame = json.writeValueAsString(event);
        for (long userId : userIds) {
            try {
                redis.convertAndSend(channel(userId), frame);
            } catch (RuntimeException e) {
                errors.increment();
                log.warn("Could not publish realtime event to user {}: {}", userId, e.toString());
            }
        }
    }
}
