package dev.instaclone.api.realtime;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * One open socket of one user. Frames go through a bounded queue drained by the socket's own
 * virtual thread, so delivering to a slow client never blocks the dispatcher or other sockets: a
 * client whose queue is full is disconnected (1013, try again later) and re-syncs over REST when
 * it reconnects. Only the writer thread sends, as the WebSocket API requires.
 */
final class RealtimeConnection {

    /** A client that cannot keep up; it reconnects with backoff and re-fetches. */
    static final CloseStatus TOO_SLOW = new CloseStatus(1013, "Too slow");
    /** No frame from the client (not even a pong) within the idle timeout. */
    static final CloseStatus NO_HEARTBEAT = new CloseStatus(4000, "No heartbeat");

    private static final TextMessage STOP = new TextMessage("");

    private final long userId;
    private final WebSocketSession session;
    private final BlockingQueue<TextMessage> outbox;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile long lastInboundNanos = System.nanoTime();
    private volatile long lastTypingNanos;

    RealtimeConnection(long userId, WebSocketSession session, int bufferFrames) {
        this.userId = userId;
        this.session = session;
        this.outbox = new ArrayBlockingQueue<>(bufferFrames);
    }

    long userId() {
        return userId;
    }

    String id() {
        return session.getId();
    }

    void start() {
        Thread.ofVirtual().name("realtime-writer-" + session.getId()).start(this::drain);
    }

    /** Queues a frame; false (and the socket is closed) if the client is too far behind. */
    boolean offer(String frame) {
        if (closed.get()) {
            return false;
        }
        if (!outbox.offer(new TextMessage(frame))) {
            close(TOO_SLOW);
            return false;
        }
        return true;
    }

    void touch() {
        lastInboundNanos = System.nanoTime();
    }

    long idleNanos(long now) {
        return now - lastInboundNanos;
    }

    /** True at most once per {@code intervalNanos}: bounds how often one socket can make the server look up a conversation. */
    boolean typingAllowed(long now, long intervalNanos) {
        if (lastTypingNanos != 0 && now - lastTypingNanos < intervalNanos) {
            return false;
        }
        lastTypingNanos = now;
        return true;
    }

    /** Idempotent; never blocks the caller (closing waits for a send in progress, so it runs on its own thread). */
    void close(CloseStatus status) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        while (!outbox.offer(STOP)) {
            outbox.clear();
        }
        if (session.isOpen()) {
            Thread.ofVirtual().name("realtime-close-" + session.getId()).start(() -> {
                try {
                    session.close(status);
                } catch (IOException | RuntimeException ignored) {
                    // Already gone.
                }
            });
        }
    }

    private void drain() {
        try {
            while (true) {
                TextMessage frame = outbox.take();
                if (frame == STOP || closed.get()) {
                    return;
                }
                session.sendMessage(frame);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            close(CloseStatus.SESSION_NOT_RELIABLE);
        }
    }
}
