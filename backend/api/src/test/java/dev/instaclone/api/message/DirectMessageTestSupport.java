package dev.instaclone.api.message;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.test.Http;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Direct message calls shared by the REST and realtime integration tests. */
public abstract class DirectMessageTestSupport extends ApiIntegrationTest {

    protected HttpResponse<String> open(TestAccount viewer, String username) {
        return post("/api/v1/conversations", Map.of("username", username), auth(viewer));
    }

    /** The pair's conversation id, opened by {@code viewer}. */
    protected String conversationId(TestAccount viewer, TestAccount peer) {
        HttpResponse<String> response = open(viewer, peer.username());
        assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
        return json(response).get("id").asString();
    }

    protected HttpResponse<String> send(TestAccount sender, String conversationId, String text) {
        return send(sender, conversationId, UUID.randomUUID().toString(), text);
    }

    protected HttpResponse<String> send(TestAccount sender, String conversationId, String clientMessageId, String text) {
        Map<String, Object> body = new HashMap<>();
        body.put("clientMessageId", clientMessageId);
        body.put("text", text);
        return post("/api/v1/conversations/" + conversationId + "/messages", body, auth(sender));
    }

    /** Sends a text and returns the new message id. */
    protected String sendText(TestAccount sender, String conversationId, String text) {
        HttpResponse<String> response = send(sender, conversationId, text);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return json(response).get("id").asString();
    }

    protected HttpResponse<String> markRead(TestAccount reader, String conversationId, String messageId) {
        return post("/api/v1/conversations/" + conversationId + "/read", Map.of("messageId", messageId), auth(reader));
    }

    protected HttpResponse<String> accept(TestAccount viewer, String conversationId) {
        return post("/api/v1/conversations/" + conversationId + "/accept", null, auth(viewer));
    }

    protected JsonNode conversation(TestAccount viewer, String conversationId) {
        HttpResponse<String> response = getAuthenticated("/api/v1/conversations/" + conversationId, viewer.accessToken());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response);
    }

    /** Conversation ids in one folder ({@code inbox} or {@code requests}), first page. */
    protected List<String> folder(TestAccount viewer, String folder) {
        HttpResponse<String> response = getAuthenticated("/api/v1/conversations?folder=" + folder, viewer.accessToken());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response).get("items").valueStream().map(item -> item.get("id").asString()).toList();
    }

    protected JsonNode unread(TestAccount viewer) {
        HttpResponse<String> response = getAuthenticated("/api/v1/me/unread", viewer.accessToken());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response);
    }

    protected void follow(TestAccount follower, TestAccount followee) {
        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(
                        URI.create(url("/api/v1/users/" + followee.username() + "/follow")))
                .header("Authorization", "Bearer " + follower.accessToken())
                .PUT(HttpRequest.BodyPublishers.noBody())
                .build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    protected static String[] auth(TestAccount account) {
        return new String[] {"Authorization", "Bearer " + account.accessToken()};
    }
}
