package dev.instaclone.api.realtime;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A realtime socket client for tests (JDK WebSocket): collects every JSON frame the server sends. */
final class TestSocket implements WebSocket.Listener, AutoCloseable {

    static final String WEB_ORIGIN = "http://localhost:5173";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
    private final CompletableFuture<Integer> closed = new CompletableFuture<>();
    private StringBuilder partial = new StringBuilder();
    private WebSocket socket;

    private TestSocket() {
    }

    static TestSocket connect(int port, String ticket) {
        return connect(port, ticket, WEB_ORIGIN);
    }

    /** Opens the socket; a refused handshake throws {@link HandshakeRefused} with the HTTP status. */
    static TestSocket connect(int port, String ticket, String origin) {
        TestSocket listener = new TestSocket();
        try {
            listener.socket = CLIENT.newWebSocketBuilder()
                    .header("Origin", origin)
                    .connectTimeout(Duration.ofSeconds(5))
                    .buildAsync(URI.create("ws://localhost:" + port + "/api/v1/realtime?ticket=" + ticket), listener)
                    .get(10, TimeUnit.SECONDS);
            return listener;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WebSocketHandshakeException refused) {
                throw new HandshakeRefused(refused.getResponse().statusCode());
            }
            throw new IllegalStateException(e.getCause());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            frames.add(JSON.readTree(partial.toString()));
            partial = new StringBuilder();
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        closed.complete(statusCode);
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        closed.complete(-1);
    }

    void send(String json) {
        socket.sendText(json, true).join();
    }

    /** The next frame matching {@code condition}, skipping others; fails after {@code timeout}. */
    JsonNode await(Predicate<JsonNode> condition, Duration timeout) {
        JsonNode frame = poll(condition, timeout);
        if (frame == null) {
            throw new AssertionError("No matching frame within " + timeout);
        }
        return frame;
    }

    JsonNode await(String type) {
        return await(frame -> type.equals(frame.path("type").asString("")), Duration.ofSeconds(10));
    }

    /** The next frame matching {@code condition} within {@code timeout}, or null. */
    JsonNode poll(Predicate<JsonNode> condition, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (true) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return null;
                }
                JsonNode frame = frames.poll(left, TimeUnit.NANOSECONDS);
                if (frame == null) {
                    return null;
                }
                if (condition.test(frame)) {
                    return frame;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The close code the server sent, waiting up to {@code timeout}. */
    int awaitClose(Duration timeout) {
        try {
            return closed.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            throw new AssertionError("Socket not closed within " + timeout, e);
        }
    }

    @Override
    public void close() {
        if (!socket.isOutputClosed()) {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").orTimeout(5, TimeUnit.SECONDS).exceptionally(e -> null).join();
        }
        socket.abort();
    }

    static final class HandshakeRefused extends RuntimeException {

        final int status;

        HandshakeRefused(int status) {
            super("Handshake refused with HTTP " + status);
            this.status = status;
        }
    }
}
