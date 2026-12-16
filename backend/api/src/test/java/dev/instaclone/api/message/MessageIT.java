package dev.instaclone.api.message;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.Http;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

class MessageIT extends DirectMessageTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void opensOneConversationPerPairFromEitherSide() {
        TestAccount ana = signup();
        TestAccount bob = signup();

        HttpResponse<String> created = open(ana, bob.username());
        HttpResponse<String> again = open(ana, bob.username().toUpperCase());
        HttpResponse<String> reverse = open(bob, ana.username());

        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode conversation = json(created);
        assertThat(conversation.get("peer").get("username").asString()).isEqualTo(bob.username());
        assertThat(conversation.get("folder").asString()).isEqualTo("INBOX");
        assertThat(conversation.get("lastMessage").isNull()).isTrue();
        assertThat(conversation.get("unreadCount").asInt()).isZero();
        assertThat(conversation.get("peerLastReadMessageId").isNull()).isTrue();
        assertThat(conversation.get("updatedAt").asString()).isNotBlank();
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json(again).get("id").asString()).isEqualTo(conversation.get("id").asString());
        assertThat(reverse.statusCode()).isEqualTo(200);
        assertThat(json(reverse).get("id").asString()).isEqualTo(conversation.get("id").asString());
        assertThat(json(reverse).get("peer").get("username").asString()).isEqualTo(ana.username());
    }

    @Test
    void concurrentOpensOfOnePairCreateExactlyOneConversation() throws Exception {
        TestAccount ana = signup();
        TestAccount bob = signup();
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<HttpResponse<String>> responses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                boolean fromAna = i % 2 == 0;
                futures.add(pool.submit(() -> {
                    start.await();
                    return fromAna ? open(ana, bob.username()) : open(bob, ana.username());
                }));
            }
            start.countDown();
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get());
            }
        }

        assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200, 201);
        assertThat(responses).filteredOn(response -> response.statusCode() == 201).hasSize(1);
        assertThat(responses.stream().map(response -> json(response).get("id").asString()).distinct()).hasSize(1);
        long low = Math.min(Long.parseLong(ana.id()), Long.parseLong(bob.id()));
        long high = Math.max(Long.parseLong(ana.id()), Long.parseLong(bob.id()));
        assertThat(jdbc.queryForObject("select count(*) from conversations where user_low_id = ? and user_high_id = ?",
                Integer.class, low, high)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from conversation_participants p join conversations c on c.id = p.conversation_id
                where c.user_low_id = ? and c.user_high_id = ?""", Integer.class, low, high)).isEqualTo(2);
    }

    @Test
    void cannotMessageYourselfOrAnUnknownUser() {
        TestAccount ana = signup();

        assertProblem(open(ana, ana.username()), 400, "/problems/cannot-message-self");
        assertProblem(open(ana, "nobody_" + uniqueUsername()), 404, "/problems/user-not-found");
        assertProblem(post("/api/v1/conversations", Map.of("username", ana.username())), 401, "/problems/unauthenticated");
    }

    @Test
    void messageFromSomeoneTheRecipientDoesNotFollowIsARequestUntilAccepted() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        assertThat(folder(bob, "requests")).as("empty conversations are not listed").doesNotContain(id);

        sendText(ana, id, "hi bob");

        assertThat(folder(ana, "inbox")).containsExactly(id);
        assertThat(folder(bob, "inbox")).isEmpty();
        assertThat(folder(bob, "requests")).containsExactly(id);
        JsonNode request = conversation(bob, id);
        assertThat(request.get("folder").asString()).isEqualTo("REQUESTS");
        assertThat(request.get("unreadCount").asInt()).isEqualTo(1);
        assertThat(request.get("lastMessage").get("text").asString()).isEqualTo("hi bob");
        assertThat(unread(bob).get("inbox").asInt()).isZero();
        assertThat(unread(bob).get("requests").asInt()).isEqualTo(1);
        assertThat(unread(ana).get("inbox").asInt()).as("the sender has nothing unread").isZero();

        assertThat(accept(bob, id).statusCode()).isEqualTo(204);
        assertThat(accept(bob, id).statusCode()).as("idempotent").isEqualTo(204);
        assertThat(accept(ana, id).statusCode()).as("already in the sender's inbox").isEqualTo(204);

        assertThat(folder(bob, "requests")).isEmpty();
        assertThat(folder(bob, "inbox")).containsExactly(id);
        assertThat(conversation(bob, id).get("folder").asString()).isEqualTo("INBOX");
        assertThat(unread(bob).get("inbox").asInt()).isEqualTo(1);
        assertThat(unread(bob).get("requests").asInt()).isZero();
    }

    @Test
    void replyingAcceptsARequest() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        sendText(ana, id, "hello?");

        sendText(bob, id, "hey");

        assertThat(folder(bob, "inbox")).containsExactly(id);
        assertThat(folder(bob, "requests")).isEmpty();
    }

    @Test
    void messageFromSomeoneTheRecipientFollowsGoesToTheInbox() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        follow(bob, ana);
        String id = conversationId(ana, bob);

        sendText(ana, id, "hi");

        assertThat(folder(bob, "inbox")).containsExactly(id);
        assertThat(folder(bob, "requests")).isEmpty();
        assertThat(unread(bob).get("inbox").asInt()).isEqualTo(1);
    }

    @Test
    void followingTheSenderLaterMovesTheRequestOnTheirNextMessage() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        sendText(ana, id, "first");
        follow(bob, ana);

        sendText(ana, id, "second");

        assertThat(folder(bob, "inbox")).containsExactly(id);
    }

    @Test
    void sendsTrimmedTextKeepingLineBreaks() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String clientMessageId = UUID.randomUUID().toString();

        HttpResponse<String> response = send(ana, id, clientMessageId, "  line one\nline two \uD83D\uDE00  \n");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        JsonNode message = json(response);
        assertThat(message.get("text").asString()).isEqualTo("line one\nline two \uD83D\uDE00");
        assertThat(message.get("kind").asString()).isEqualTo("TEXT");
        assertThat(message.get("conversationId").asString()).isEqualTo(id);
        assertThat(message.get("senderId").asString()).isEqualTo(ana.id());
        assertThat(message.get("clientMessageId").asString()).isEqualTo(clientMessageId);
        assertThat(message.get("post").isNull()).isTrue();
        assertThat(message.get("id").isString()).isTrue();
        assertThat(message.get("createdAt").asString()).isNotBlank();
    }

    @Test
    void rejectsInvalidMessages() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String emoji = "\uD83D\uDE00";

        assertProblem(send(ana, id, "   \n "), 400, "/problems/validation");
        assertProblem(send(ana, id, null), 400, "/problems/validation");
        assertProblem(send(ana, id, "a".repeat(1001)), 400, "/problems/validation");
        assertProblem(send(ana, id, null, "hi"), 400, "/problems/validation");
        assertProblem(send(ana, id, "not-a-uuid", "hi"), 400, "/problems/validation");
        Map<String, Object> both = new HashMap<>(Map.of("clientMessageId", UUID.randomUUID().toString(), "text", "hi",
                "postId", "1"));
        assertProblem(post("/api/v1/conversations/" + id + "/messages", both, auth(ana)), 400, "/problems/validation");
        assertThat(send(ana, id, " " + emoji.repeat(1000) + " ").statusCode()).isEqualTo(201);
        assertThat(jdbc.queryForObject("select count(*) from messages where conversation_id = ?", Integer.class,
                Long.parseLong(id))).isEqualTo(1);
    }

    @Test
    void repeatingAClientMessageIdReturnsTheOriginalMessage() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String clientMessageId = UUID.randomUUID().toString();

        HttpResponse<String> first = send(ana, id, clientMessageId, "only once");
        HttpResponse<String> retry = send(ana, id, clientMessageId, "only once");

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(json(retry).get("id").asString()).isEqualTo(json(first).get("id").asString());
        assertThat(messageCount(id)).isEqualTo(1);
        assertThat(conversation(bob, id).get("unreadCount").asInt()).as("counted once").isEqualTo(1);
        assertThat(send(bob, id, clientMessageId, "same uuid, other sender").statusCode())
                .as("the key is per sender").isEqualTo(201);
        String other = conversationId(ana, signup());
        assertProblem(send(ana, other, clientMessageId, "reused"), 409, "/problems/client-message-id-reused");
    }

    @Test
    void concurrentDuplicateSendsStoreOneMessage() throws Exception {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String clientMessageId = UUID.randomUUID().toString();
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<HttpResponse<String>> responses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            Callable<HttpResponse<String>> sendOnce = () -> {
                start.await();
                return send(ana, id, clientMessageId, "racing");
            };
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(sendOnce));
            }
            start.countDown();
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get());
            }
        }

        assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200, 201);
        assertThat(responses).filteredOn(response -> response.statusCode() == 201).hasSize(1);
        assertThat(responses.stream().map(response -> json(response).get("id").asString()).distinct()).hasSize(1);
        assertThat(messageCount(id)).isEqualTo(1);
        assertThat(conversation(bob, id).get("unreadCount").asInt()).isEqualTo(1);
    }

    @Test
    void sharesAPublishedPostAndShowsItUnavailableOnceDeleted() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(bob, ana);
        String postId = createPost(ana, "sunset");
        String processing = createProcessingPost(ana);

        HttpResponse<String> response = share(bob, id, postId);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        JsonNode message = json(response);
        assertThat(message.get("kind").asString()).isEqualTo("POST_SHARE");
        assertThat(message.get("text").isNull()).isTrue();
        assertThat(message.get("post").get("id").asString()).isEqualTo(postId);
        assertThat(message.get("post").get("author").get("username").asString()).isEqualTo(ana.username());
        assertThat(message.get("post").get("caption").asString()).isEqualTo("sunset");
        assertThat(message.get("post").has("thumbnailUrl")).isTrue();
        assertProblem(share(bob, id, processing), 404, "/problems/post-not-found");
        assertProblem(share(bob, id, "123"), 404, "/problems/post-not-found");

        HttpResponse<String> deleted = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/posts/" + postId)))
                .header("Authorization", "Bearer " + ana.accessToken())
                .DELETE()
                .build());
        assertThat(deleted.statusCode()).isEqualTo(204);

        JsonNode page = messages(ana, id, "");
        assertThat(page.get("items").get(0).get("kind").asString()).isEqualTo("POST_SHARE");
        assertThat(page.get("items").get(0).get("post").isNull()).isTrue();
        assertThat(conversation(ana, id).get("lastMessage").get("post").isNull()).isTrue();
    }

    @Test
    void pagesThroughMessagesNewestFirst() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        List<String> sent = new ArrayList<>();
        for (int i = 0; i < 35; i++) {
            sent.add(sendText(i % 2 == 0 ? ana : bob, id, "message " + i));
        }

        JsonNode first = messages(bob, id, "");
        JsonNode second = messages(bob, id, "?before=" + first.get("nextCursor").asString());
        JsonNode small = messages(bob, id, "?limit=10");

        List<String> newestFirst = sent.reversed();
        assertThat(ids(first)).containsExactlyElementsOf(newestFirst.subList(0, 30));
        assertThat(ids(second)).containsExactlyElementsOf(newestFirst.subList(30, 35));
        assertThat(second.get("nextCursor").isNull()).isTrue();
        assertThat(ids(small)).containsExactlyElementsOf(newestFirst.subList(0, 10));
        assertThat(messages(bob, id, "?limit=100").get("items").size()).isEqualTo(35);
        assertProblem(getAuthenticated("/api/v1/conversations/" + id + "/messages?limit=101", bob.accessToken()), 400,
                "/problems/invalid-page-size");
        assertProblem(getAuthenticated("/api/v1/conversations/" + id + "/messages?before=bogus", bob.accessToken()), 400,
                "/problems/invalid-cursor");
    }

    @Test
    void listsConversationsByLastActivityWithPages() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        TestAccount cy = signup();
        TestAccount dee = signup();
        String withBob = conversationId(ana, bob);
        String withCy = conversationId(ana, cy);
        String withDee = conversationId(ana, dee);
        sendText(ana, withBob, "1");
        sendText(ana, withCy, "2");
        sendText(ana, withDee, "3");
        sendText(bob, withBob, "4");

        JsonNode first = json(getAuthenticated("/api/v1/conversations?limit=2", ana.accessToken()));
        JsonNode second = json(getAuthenticated("/api/v1/conversations?folder=INBOX&limit=2&cursor="
                + first.get("nextCursor").asString(), ana.accessToken()));

        assertThat(ids(first)).containsExactly(withBob, withDee);
        assertThat(first.get("items").get(0).get("lastMessage").get("text").asString()).isEqualTo("4");
        assertThat(first.get("items").get(0).get("unreadCount").asInt()).isEqualTo(1);
        assertThat(first.get("items").get(0).get("peer").get("username").asString()).isEqualTo(bob.username());
        assertThat(ids(second)).containsExactly(withCy);
        assertThat(second.get("nextCursor").isNull()).isTrue();
        assertProblem(getAuthenticated("/api/v1/conversations?folder=archive", ana.accessToken()), 400,
                "/problems/validation");
        assertProblem(getAuthenticated("/api/v1/conversations?cursor=bogus", ana.accessToken()), 400,
                "/problems/invalid-cursor");
    }

    @Test
    void readPositionOnlyMovesForwardAndDrivesUnreadCounts() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        follow(bob, ana);
        String id = conversationId(ana, bob);
        String m1 = sendText(ana, id, "one");
        String m2 = sendText(ana, id, "two");
        String m3 = sendText(ana, id, "three");
        assertThat(conversation(bob, id).get("unreadCount").asInt()).isEqualTo(3);
        assertThat(unread(bob).get("inbox").asInt()).isEqualTo(1);

        assertThat(markRead(bob, id, m2).statusCode()).isEqualTo(204);
        assertThat(conversation(bob, id).get("unreadCount").asInt()).isEqualTo(1);
        assertThat(conversation(ana, id).get("peerLastReadMessageId").asString()).isEqualTo(m2);

        assertThat(markRead(bob, id, m1).statusCode()).isEqualTo(204);
        assertThat(conversation(ana, id).get("peerLastReadMessageId").asString()).as("never backwards").isEqualTo(m2);
        assertThat(conversation(bob, id).get("unreadCount").asInt()).isEqualTo(1);

        String reply = sendText(bob, id, "my own message is never unread for me");
        assertThat(conversation(bob, id).get("unreadCount").asInt()).isEqualTo(1);
        assertThat(conversation(ana, id).get("unreadCount").asInt()).isEqualTo(1);

        assertThat(markRead(bob, id, m3).statusCode()).isEqualTo(204);
        assertThat(conversation(bob, id).get("unreadCount").asInt()).isZero();
        assertThat(unread(bob).get("inbox").asInt()).isZero();
        assertThat(markRead(ana, id, reply).statusCode()).isEqualTo(204);
        assertThat(unread(ana).get("inbox").asInt()).isZero();
        assertThat(conversation(bob, id).get("peerLastReadMessageId").asString()).isEqualTo(reply);

        String elsewhere = sendText(ana, conversationId(ana, signup()), "other conversation");
        assertProblem(markRead(bob, id, elsewhere), 400, "/problems/validation");
        assertProblem(markRead(bob, id, "nope"), 400, "/problems/validation");
    }

    @Test
    void readingARequestIsNotRevealedUntilAccepted() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String m1 = sendText(ana, id, "hi");

        assertThat(markRead(bob, id, m1).statusCode()).isEqualTo(204);

        assertThat(conversation(bob, id).get("unreadCount").asInt()).isZero();
        assertThat(unread(bob).get("requests").asInt()).isZero();
        assertThat(conversation(ana, id).get("peerLastReadMessageId").isNull()).isTrue();
        accept(bob, id);
        assertThat(conversation(ana, id).get("peerLastReadMessageId").asString()).isEqualTo(m1);
    }

    @Test
    void onlyParticipantsCanSeeOrUseAConversation() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        TestAccount eve = signup();
        String id = conversationId(ana, bob);
        String m1 = sendText(ana, id, "private");
        String base = "/api/v1/conversations/" + id;

        assertProblem(getAuthenticated(base, eve.accessToken()), 404, "/problems/conversation-not-found");
        assertProblem(getAuthenticated(base + "/messages", eve.accessToken()), 404, "/problems/conversation-not-found");
        assertProblem(send(eve, id, "let me in"), 404, "/problems/conversation-not-found");
        assertProblem(accept(eve, id), 404, "/problems/conversation-not-found");
        assertProblem(markRead(eve, id, m1), 404, "/problems/conversation-not-found");
        assertProblem(getAuthenticated("/api/v1/conversations/not-a-number", eve.accessToken()), 404,
                "/problems/conversation-not-found");
        assertProblem(get(base), 401, "/problems/unauthenticated");
        assertProblem(get("/api/v1/me/unread"), 401, "/problems/unauthenticated");
        assertThat(messageCount(id)).isEqualTo(1);
    }

    @Test
    void sendingIsRateLimitedPerUserButRetriesAreNot() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        String id = conversationId(ana, bob);
        String firstClientId = UUID.randomUUID().toString();
        assertThat(send(ana, id, firstClientId, "0").statusCode()).isEqualTo(201);

        // 30 per minute in fixed windows: within at most two windows (61 sends) one must be refused.
        HttpResponse<String> limited = null;
        int sent = 1;
        while (sent <= 61) {
            HttpResponse<String> response = send(ana, id, Integer.toString(sent));
            if (response.statusCode() == 429) {
                limited = response;
                break;
            }
            assertThat(response.statusCode()).isEqualTo(201);
            sent++;
        }

        assertThat(limited).as("a send was refused").isNotNull();
        assertThat(sent).isBetween(30, 60);
        assertProblem(limited, 429, "/problems/rate-limited");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(messageCount(id)).isEqualTo(sent);
        assertThat(send(ana, id, firstClientId, "0").statusCode()).as("a retry is not a new message").isEqualTo(200);
        assertThat(send(bob, id, "others are unaffected").statusCode()).isEqualTo(201);
    }

    private HttpResponse<String> share(TestAccount sender, String conversationId, String postId) {
        return post("/api/v1/conversations/" + conversationId + "/messages",
                Map.of("clientMessageId", UUID.randomUUID().toString(), "postId", postId), auth(sender));
    }

    private JsonNode messages(TestAccount viewer, String conversationId, String query) {
        HttpResponse<String> response = getAuthenticated("/api/v1/conversations/" + conversationId + "/messages" + query,
                viewer.accessToken());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response);
    }

    private int messageCount(String conversationId) {
        return jdbc.queryForObject("select count(*) from messages where conversation_id = ?", Integer.class,
                Long.parseLong(conversationId));
    }

    private static List<String> ids(JsonNode page) {
        Set<String> seen = new HashSet<>();
        List<String> ids = page.get("items").valueStream().map(item -> item.get("id").asString()).toList();
        assertThat(ids).allMatch(seen::add);
        return ids;
    }

    private String createPost(TestAccount author, String caption) {
        HttpResponse<String> response = post("/api/v1/posts",
                Map.of("mediaIds", List.of(Long.toString(uploadAndConfirm(author))), "caption", caption),
                auth(author));
        assertThat(response.statusCode()).isEqualTo(201);
        String postId = json(response).get("id").asString();
        publish(postId);
        return postId;
    }

    private String createProcessingPost(TestAccount author) {
        HttpResponse<String> response = post("/api/v1/posts",
                Map.of("mediaIds", List.of(Long.toString(uploadAndConfirm(author)))), auth(author));
        assertThat(response.statusCode()).isEqualTo(201);
        return json(response).get("id").asString();
    }
}
