package dev.instaclone.api.realtime;

import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;

final class RealtimeTestSupport {

    private RealtimeTestSupport() {
    }

    /**
     * Waits until frames published to the user's channel reach {@code socket}: the server
     * subscribes right after the handshake, and a test event sent before that would be lost.
     */
    static void awaitSubscribed(StringRedisTemplate redis, TestSocket socket, String userId) {
        String probe = UUID.randomUUID().toString();
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            redis.convertAndSend("rt:user:" + userId, "{\"type\":\"probe\",\"id\":\"" + probe + "\"}");
            JsonNode received = socket.poll(frame -> probe.equals(frame.path("id").asString("")), Duration.ofMillis(200));
            if (received != null) {
                return;
            }
        }
        throw new AssertionError("The socket of user " + userId + " was not subscribed within 10 s");
    }
}
