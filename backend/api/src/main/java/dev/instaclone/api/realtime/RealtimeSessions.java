package dev.instaclone.api.realtime;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * The sockets open on this API instance, by user, and this instance's Valkey subscriptions: the
 * instance is subscribed to {@code rt:user:<id>} exactly while it holds a socket of that user, and
 * forwards every frame published there to each of the user's sockets. Frames are dispatched on one
 * thread, so each socket receives them in publish order.
 *
 * <p>Also the heartbeat: every {@code heartbeat-interval} each socket gets a {@code ping}; a socket
 * that sent nothing for {@code idle-timeout} is closed. On shutdown every socket is closed with
 * 1001 (going away) so clients reconnect to another instance.
 */
@Component
public class RealtimeSessions implements MessageListener, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RealtimeSessions.class);

    static final String PING = "{\"type\":\"ping\"}";

    /** Never published to; see {@link #ensureListening()}. */
    private static final ChannelTopic KEEP_LISTENING = new ChannelTopic("rt:keep-listening");
    private static final MessageListener IGNORE = (message, pattern) -> {
    };

    private final ConcurrentHashMap<Long, Set<RealtimeConnection>> byUser = new ConcurrentHashMap<>();
    /** Serializes subscribe/unsubscribe per user (striped: a user's first socket and last close never race). */
    private final ReentrantLock[] locks = new ReentrantLock[64];
    private final ReentrantLock listeningLock = new ReentrantLock();
    private final AtomicInteger connections = new AtomicInteger();
    private final RedisConnectionFactory connectionFactory;
    private final RealtimeProperties properties;
    private volatile RedisMessageListenerContainer container;
    private volatile ExecutorService dispatcher;
    private volatile ScheduledExecutorService heartbeat;

    public RealtimeSessions(RedisConnectionFactory connectionFactory, RealtimeProperties properties,
            MeterRegistry meters) {
        this.connectionFactory = connectionFactory;
        this.properties = properties;
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
        Gauge.builder("realtime.connections", connections, AtomicInteger::get)
                .description("Realtime sockets open on this instance")
                .register(meters);
    }

    /** Tracks the socket and subscribes to its user's channel if it is the user's first here. */
    void register(RealtimeConnection connection) {
        long userId = connection.userId();
        ReentrantLock lock = lock(userId);
        lock.lock();
        try {
            Set<RealtimeConnection> sockets = byUser.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet());
            boolean first = sockets.isEmpty();
            sockets.add(connection);
            connections.incrementAndGet();
            if (first) {
                try {
                    ensureListening();
                    container.addMessageListener(this, topic(userId));
                } catch (RuntimeException e) {
                    remove(connection);
                    throw e;
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Subscribes to a permanent channel, one thread at a time, before any user channel. The container
     * starts listening with its first channel and stops with its last; a channel added by another
     * thread while it is starting is recorded but never subscribed, so users connecting together
     * (after a deployment, say) would stay connected without receiving anything.
     */
    private void ensureListening() {
        if (container.isListening()) {
            return;
        }
        listeningLock.lock();
        try {
            if (!container.isListening()) {
                container.addMessageListener(IGNORE, KEEP_LISTENING);
            }
        } finally {
            listeningLock.unlock();
        }
    }

    /** Forgets the socket and unsubscribes if it was the user's last here. */
    void unregister(RealtimeConnection connection) {
        long userId = connection.userId();
        ReentrantLock lock = lock(userId);
        lock.lock();
        try {
            if (remove(connection) && !byUser.containsKey(userId)) {
                try {
                    container.removeMessageListener(this, topic(userId));
                } catch (RuntimeException e) {
                    log.warn("Could not unsubscribe from {}: {}", topic(userId).getTopic(), e.toString());
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Called by the listener container for every frame published to a subscribed user channel. */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        if (!channel.startsWith(RealtimePublisher.CHANNEL_PREFIX)) {
            return;
        }
        long userId;
        try {
            userId = Long.parseLong(channel.substring(RealtimePublisher.CHANNEL_PREFIX.length()));
        } catch (NumberFormatException e) {
            return;
        }
        Set<RealtimeConnection> sockets = byUser.get(userId);
        if (sockets == null) {
            return;
        }
        String frame = new String(message.getBody(), StandardCharsets.UTF_8);
        for (RealtimeConnection socket : sockets) {
            socket.offer(frame);
        }
    }

    private boolean remove(RealtimeConnection connection) {
        boolean[] removed = {false};
        byUser.computeIfPresent(connection.userId(), (id, sockets) -> {
            removed[0] = sockets.remove(connection);
            return sockets.isEmpty() ? null : sockets;
        });
        if (removed[0]) {
            connections.decrementAndGet();
        }
        return removed[0];
    }

    private void beat() {
        long now = System.nanoTime();
        long idleLimit = properties.idleTimeout().toNanos();
        for (Set<RealtimeConnection> sockets : byUser.values()) {
            for (RealtimeConnection socket : sockets) {
                if (socket.idleNanos(now) > idleLimit) {
                    socket.close(RealtimeConnection.NO_HEARTBEAT);
                } else {
                    socket.offer(PING);
                }
            }
        }
    }

    private ReentrantLock lock(long userId) {
        return locks[(int) Math.floorMod(userId, (long) locks.length)];
    }

    private static ChannelTopic topic(long userId) {
        return new ChannelTopic(RealtimePublisher.channel(userId));
    }

    @Override
    public void start() {
        dispatcher = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("realtime-dispatch").factory());
        RedisMessageListenerContainer listeners = new RedisMessageListenerContainer();
        listeners.setConnectionFactory(connectionFactory);
        listeners.setTaskExecutor(dispatcher);
        listeners.afterPropertiesSet();
        listeners.start();
        container = listeners;
        try {
            ensureListening();
        } catch (RuntimeException e) {
            log.warn("Valkey is not reachable yet; subscribing with the first socket: {}", e.toString());
        }
        long interval = properties.heartbeatInterval().toMillis();
        heartbeat = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("realtime-heartbeat").factory());
        heartbeat.scheduleAtFixedRate(() -> {
            try {
                beat();
            } catch (RuntimeException e) {
                log.warn("Realtime heartbeat failed: {}", e.toString());
            }
        }, interval, interval, TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        heartbeat.shutdownNow();
        for (Set<RealtimeConnection> sockets : byUser.values()) {
            for (RealtimeConnection socket : sockets) {
                socket.close(CloseStatus.GOING_AWAY);
            }
        }
        try {
            container.destroy();
        } catch (Exception e) {
            log.warn("Could not stop the realtime listener container: {}", e.toString());
        }
        dispatcher.shutdownNow();
        container = null;
    }

    @Override
    public boolean isRunning() {
        return container != null;
    }

    /** Running before the web server accepts the first socket, until after it stopped accepting. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 4096;
    }
}
