package dev.instaclone.api.realtime;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Realtime socket settings ({@code app.realtime}).
 *
 * @param ticketTtl how long a connection ticket can be redeemed
 * @param heartbeatInterval how often the server pings every socket
 * @param idleTimeout a socket that sent nothing (not even a pong) for this long is closed
 * @param sendBufferFrames frames queued for one socket; a client that falls further behind is disconnected
 * @param maxInboundFrameBytes largest frame a client may send
 */
@ConfigurationProperties("app.realtime")
public record RealtimeProperties(Duration ticketTtl, Duration heartbeatInterval, Duration idleTimeout,
        int sendBufferFrames, int maxInboundFrameBytes) {
}
