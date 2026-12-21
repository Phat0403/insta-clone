package dev.instaclone.api.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.instaclone.api.ApiApplication;
import dev.instaclone.api.message.DirectMessageTestSupport;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.common.test.SharedPostgres;
import dev.instaclone.common.test.SharedValkey;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * A second API instance next to the test application, sharing Postgres and Valkey as replicas
 * behind a load balancer do. It runs with short realtime timings (1 s tickets, 1 s heartbeat,
 * 3 s idle timeout) so expiry and the heartbeat can be observed.
 */
class RealtimeClusterIT extends DirectMessageTestSupport {

    private static ConfigurableApplicationContext second;
    private static int secondPort;

    @Autowired
    StringRedisTemplate redis;

    @BeforeAll
    static void startSecondInstance() {
        second = new SpringApplicationBuilder(ApiApplication.class).run(
                "--server.port=0",
                "--management.server.port=0",
                "--spring.flyway.enabled=false",
                "--spring.datasource.url=" + SharedPostgres.POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + SharedPostgres.POSTGRES.getUsername(),
                "--spring.datasource.password=" + SharedPostgres.POSTGRES.getPassword(),
                "--spring.data.redis.host=" + SharedValkey.VALKEY.getHost(),
                "--spring.data.redis.port=" + SharedValkey.VALKEY.getMappedPort(6379),
                "--app.storage.endpoint=" + SharedMinio.MINIO.getS3URL(),
                "--app.storage.public-endpoint=" + SharedMinio.MINIO.getS3URL(),
                "--app.storage.bucket=" + SharedMinio.BUCKET,
                "--app.storage.uploads-bucket=" + SharedMinio.UPLOADS_BUCKET,
                "--app.storage.access-key=" + SharedMinio.MINIO.getUserName(),
                "--app.storage.secret-key=" + SharedMinio.MINIO.getPassword(),
                "--app.media.public-base-url=" + SharedMinio.MINIO.getS3URL() + "/" + SharedMinio.BUCKET,
                "--app.realtime.ticket-ttl=1s",
                "--app.realtime.heartbeat-interval=1s",
                "--app.realtime.idle-timeout=3s");
        secondPort = ((WebServerApplicationContext) second).getWebServer().getPort();
    }

    @AfterAll
    static void stopSecondInstance() {
        if (second != null) {
            second.close();
        }
    }

    @Test
    void aMessageSentThroughOneInstanceReachesSocketsOnBoth() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        try (TestSocket onFirst = TestSocket.connect(port, ticket(port, ana));
                TestSocket onSecond = TestSocket.connect(secondPort, ticket(secondPort, ana))) {
            RealtimeTestSupport.awaitSubscribed(redis, onFirst, ana.id());
            RealtimeTestSupport.awaitSubscribed(redis, onSecond, ana.id());

            String messageId = sendText(bob, id, "across instances");

            assertThat(onFirst.await("message.created").get("message").get("id").asString()).isEqualTo(messageId);
            assertThat(onSecond.await("message.created").get("message").get("id").asString()).isEqualTo(messageId);
        }
    }

    /** Everyone reconnects at once after a deployment: nobody may end up connected but unsubscribed. */
    @Test
    void usersConnectingAtTheSameMomentAllReceiveEvents() throws Exception {
        int users = 30;
        List<TestAccount> accounts = new ArrayList<>();
        for (int i = 0; i < users; i++) {
            accounts.add(signup());
        }
        CyclicBarrier ready = new CyclicBarrier(users);
        List<TestSocket> sockets = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(users)) {
            List<Future<TestSocket>> connecting = accounts.stream()
                    .map(account -> executor.submit(() -> {
                        String ticket = ticket(secondPort, account);
                        ready.await();
                        return TestSocket.connect(secondPort, ticket);
                    }))
                    .toList();
            for (Future<TestSocket> socket : connecting) {
                sockets.add(socket.get());
            }

            for (int i = 0; i < users; i++) {
                RealtimeTestSupport.awaitSubscribed(redis, sockets.get(i), accounts.get(i).id());
            }
        } finally {
            sockets.forEach(TestSocket::close);
        }
    }

    @Test
    void anExpiredTicketIsRefused() throws InterruptedException {
        String ticket = ticket(secondPort, signup());

        Thread.sleep(1500);

        assertThatThrownBy(() -> TestSocket.connect(secondPort, ticket))
                .isInstanceOfSatisfying(TestSocket.HandshakeRefused.class,
                        refused -> assertThat(refused.status).isEqualTo(401));
    }

    @Test
    void serverPingsAndClosesSocketsThatStopAnswering() {
        TestAccount ana = signup();
        try (TestSocket answering = TestSocket.connect(secondPort, ticket(secondPort, ana));
                TestSocket silent = TestSocket.connect(secondPort, ticket(secondPort, ana))) {

            assertThat(silent.await("ping")).isNotNull();
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < until) {
                answering.await("ping");
                answering.send("{\"type\":\"pong\"}");
            }

            assertThat(silent.awaitClose(Duration.ofSeconds(5))).isEqualTo(4000);
            answering.await("ping");
        }
    }

    private String ticket(int instancePort, TestAccount account) {
        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + instancePort + "/api/v1/realtime/ticket"))
                .header("Authorization", "Bearer " + account.accessToken())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response).get("ticket").asString();
    }
}
