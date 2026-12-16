package dev.instaclone.api.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.instaclone.api.message.DirectMessageTestSupport;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;

class RealtimeIT extends DirectMessageTestSupport {

    private static final Duration QUIET = Duration.ofMillis(700);

    @Autowired
    StringRedisTemplate redis;

    @Test
    void issuesShortLivedTicketsToAuthenticatedUsersOnly() {
        TestAccount ana = signup();

        HttpResponse<String> response = post("/api/v1/realtime/ticket", null, auth(ana));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.get("expiresIn").asInt()).isEqualTo(30);
        String ticket = body.get("ticket").asString();
        assertThat(ticket).hasSizeGreaterThanOrEqualTo(32);
        assertThat(redis.getExpire("rt:ticket:" + ticket)).isBetween(1L, 30L);
        assertThat(redis.opsForValue().get("rt:ticket:" + ticket)).isEqualTo(ana.id());
        assertProblem(post("/api/v1/realtime/ticket", null), 401, "/problems/unauthenticated");
    }

    @Test
    void aTicketOpensOneSocketOnly() {
        TestAccount ana = signup();
        String ticket = ticket(ana);

        try (TestSocket socket = TestSocket.connect(port, ticket)) {
            assertThat(socket).isNotNull();
            assertRefused(() -> TestSocket.connect(port, ticket), 401);
        }
        assertRefused(() -> TestSocket.connect(port, "unknown-ticket"), 401);
        assertRefused(() -> TestSocket.connect(port, ""), 401);
        assertThat(redis.hasKey("rt:ticket:" + ticket)).isFalse();
    }

    @Test
    void handshakeFromAForeignOriginIsRefusedWithoutUsingTheTicket() {
        TestAccount ana = signup();
        String ticket = ticket(ana);

        assertRefused(() -> TestSocket.connect(port, ticket, "https://evil.example"), 403);

        try (TestSocket socket = TestSocket.connect(port, ticket)) {
            assertThat(socket).isNotNull();
        }
    }

    @Test
    void newMessagesReachEverySocketOfBothParticipants() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        try (TestSocket anaTab1 = subscribed(ana);
                TestSocket anaTab2 = subscribed(ana);
                TestSocket bobTab = subscribed(bob)) {

            String messageId = sendText(bob, id, "hello over the socket");

            for (TestSocket socket : new TestSocket[] {anaTab1, anaTab2, bobTab}) {
                JsonNode event = socket.await("message.created");
                assertThat(event.get("conversationId").asString()).isEqualTo(id);
                assertThat(event.get("message").get("id").asString()).isEqualTo(messageId);
                assertThat(event.get("message").get("text").asString()).isEqualTo("hello over the socket");
                assertThat(event.get("message").get("senderId").asString()).isEqualTo(bob.id());
            }
        }
    }

    @Test
    void aRetriedSendIsNotAnnouncedAgain() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        try (TestSocket anaSocket = subscribed(ana)) {
            String clientMessageId = UUID.randomUUID().toString();
            assertThat(send(bob, id, clientMessageId, "once").statusCode()).isEqualTo(201);
            assertThat(send(bob, id, clientMessageId, "once").statusCode()).isEqualTo(200);
            String next = sendText(bob, id, "next");

            anaSocket.await("message.created");
            JsonNode second = anaSocket.await("message.created");
            assertThat(second.get("message").get("id").asString()).isEqualTo(next);
        }
    }

    @Test
    void acceptAndReadsAreAnnouncedButReadingARequestStaysPrivate() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String m1 = sendText(ana, id, "hi bob");
        try (TestSocket anaSocket = subscribed(ana); TestSocket bobSocket = subscribed(bob)) {

            assertThat(markRead(bob, id, m1).statusCode()).isEqualTo(204);
            JsonNode ownRead = bobSocket.await("conversation.read");
            assertThat(ownRead.get("messageId").asString()).isEqualTo(m1);
            assertThat(accept(bob, id).statusCode()).isEqualTo(204);

            JsonNode accepted = anaSocket.await(frame -> {
                assertThat(frame.path("type").asString("")).as("request read revealed").isNotEqualTo("conversation.read");
                return "conversation.accepted".equals(frame.path("type").asString(""));
            }, Duration.ofSeconds(10));
            assertThat(accepted.get("conversationId").asString()).isEqualTo(id);
            assertThat(bobSocket.await("conversation.accepted").get("conversationId").asString()).isEqualTo(id);

            String m2 = sendText(ana, id, "seen?");
            assertThat(markRead(bob, id, m2).statusCode()).isEqualTo(204);
            JsonNode read = anaSocket.await("conversation.read");
            assertThat(read.get("conversationId").asString()).isEqualTo(id);
            assertThat(read.get("readerId").asString()).isEqualTo(bob.id());
            assertThat(read.get("messageId").asString()).isEqualTo(m2);
        }
    }

    @Test
    void typingIsRelayedToTheOtherParticipantOnly() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        TestAccount eve = signup();
        String id = conversationId(ana, bob);
        try (TestSocket anaSocket = subscribed(ana);
                TestSocket bobSocket = subscribed(bob);
                TestSocket eveSocket = subscribed(eve)) {

            eveSocket.send("{\"type\":\"typing\",\"conversationId\":\"" + id + "\"}");
            anaSocket.send("{\"type\":\"typing\",\"conversationId\":\"" + id + "\"}");

            JsonNode typing = bobSocket.await("typing");
            assertThat(typing.get("conversationId").asString()).isEqualTo(id);
            assertThat(typing.get("userId").asString()).isEqualTo(ana.id());
            assertThat(bobSocket.poll(frame -> "typing".equals(frame.path("type").asString("")), QUIET))
                    .as("nothing from a non-participant").isNull();
            assertThat(anaSocket.poll(frame -> "typing".equals(frame.path("type").asString("")), QUIET))
                    .as("not echoed to the typist").isNull();
        }
    }

    private String ticket(TestAccount account) {
        HttpResponse<String> response = post("/api/v1/realtime/ticket", null, auth(account));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response).get("ticket").asString();
    }

    /** A connected socket whose user channel is already subscribed (so no event can be missed). */
    private TestSocket subscribed(TestAccount account) {
        TestSocket socket = TestSocket.connect(port, ticket(account));
        RealtimeTestSupport.awaitSubscribed(redis, socket, account.id());
        return socket;
    }

    private static void assertRefused(Runnable connect, int status) {
        assertThatThrownBy(connect::run)
                .isInstanceOfSatisfying(TestSocket.HandshakeRefused.class,
                        refused -> assertThat(refused.status).isEqualTo(status));
    }
}
