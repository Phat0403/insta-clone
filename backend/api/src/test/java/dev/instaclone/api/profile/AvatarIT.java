package dev.instaclone.api.profile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.common.test.Http;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

class AvatarIT extends ApiIntegrationTest {


    @Autowired
    JdbcTemplate jdbc;

    @Test
    void setAvatarIsVisibleToEveryone() {
        TestAccount ana = signup();
        long media = uploadAvatarAndConfirm(ana);

        HttpResponse<String> response = setAvatar(ana, Long.toString(media));

        assertThat(response.statusCode()).isEqualTo(200);
        String url = json(response).get("avatarUrl").asString();
        assertThat(url).endsWith("/originals/" + media);
        assertThat(json(getAuthenticated("/api/v1/users/" + ana.username(), signup().accessToken())).get("avatarUrl").asString())
                .isEqualTo(url);
        assertThat(json(getAuthenticated("/api/v1/me", ana.accessToken())).get("avatarUrl").asString()).isEqualTo(url);
        assertThat(Http.get(url).statusCode()).isEqualTo(200);
    }

    @Test
    void replacingTheAvatarReleasesThePreviousImage() {
        TestAccount ana = signup();
        long first = uploadAvatarAndConfirm(ana);
        long second = uploadAvatarAndConfirm(ana);
        setAvatar(ana, Long.toString(first));

        JsonNode profile = json(setAvatar(ana, Long.toString(second)));

        assertThat(profile.get("avatarUrl").asString()).endsWith("/originals/" + second);
        assertThat(attachment(first)).containsEntry("attached", false).containsEntry("detached", true);
        assertThat(attachment(second)).containsEntry("attached", true);
    }

    @Test
    void aPrivatePostUploadCannotBecomeTheAvatar() {
        TestAccount ana = signup();
        long postImage = uploadAndConfirm(ana);

        assertProblem(setAvatar(ana, Long.toString(postImage)), 409, "/problems/media-not-for-avatar");
        assertThat(attachment(postImage)).containsEntry("attached", false);
    }

    @Test
    void settingTheSameAvatarAgainChangesNothing() {
        TestAccount ana = signup();
        long media = uploadAvatarAndConfirm(ana);
        setAvatar(ana, Long.toString(media));

        assertThat(setAvatar(ana, Long.toString(media)).statusCode()).isEqualTo(200);
        assertThat(attachment(media)).containsEntry("attached", true);
    }

    @Test
    void removingTheAvatar() {
        TestAccount ana = signup();
        long media = uploadAvatarAndConfirm(ana);
        setAvatar(ana, Long.toString(media));

        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/me/avatar")))
                .header("Authorization", "Bearer " + ana.accessToken()).DELETE().build());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(json(getAuthenticated("/api/v1/users/" + ana.username(), ana.accessToken())).get("avatarUrl").isNull())
                .isTrue();
        assertThat(attachment(media)).containsEntry("attached", false).containsEntry("detached", true);
    }

    @Test
    void pendingMediaIsRefusedAndTheCurrentAvatarKept() {
        TestAccount ana = signup();
        long current = uploadAvatarAndConfirm(ana);
        setAvatar(ana, Long.toString(current));
        String pending = json(post("/api/v1/media/upload-urls", Map.of("contentType", "image/png", "sizeBytes", 10),
                "Authorization", "Bearer " + ana.accessToken())).get("mediaId").asString();

        assertProblem(setAvatar(ana, pending), 409, "/problems/media-not-uploaded");
        assertThat(avatarUrl(ana)).endsWith("/originals/" + current);
    }

    @Test
    void anotherUsersMediaIsNotFoundAndTheCurrentAvatarKept() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        long anasMedia = uploadAvatarAndConfirm(ana);
        long bobsAvatar = uploadAvatarAndConfirm(bob);
        setAvatar(bob, Long.toString(bobsAvatar));

        assertProblem(setAvatar(bob, Long.toString(anasMedia)), 404, "/problems/media-not-found");
        assertThat(avatarUrl(bob)).endsWith("/originals/" + bobsAvatar);
    }

    @Test
    void newAccountsHaveNoAvatar() {
        TestAccount ana = signup();

        assertThat(json(getAuthenticated("/api/v1/users/" + ana.username(), ana.accessToken())).get("avatarUrl").isNull())
                .isTrue();
    }

    private String avatarUrl(TestAccount account) {
        return json(getAuthenticated("/api/v1/users/" + account.username(), account.accessToken())).get("avatarUrl").asString();
    }

    private Map<String, Object> attachment(long mediaId) {
        return jdbc.queryForMap("select attached_at is not null as attached, detached_at is not null as detached "
                + "from media where id = ?", mediaId);
    }

    private HttpResponse<String> setAvatar(TestAccount account, String mediaId) {
        return Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/me/avatar")))
                .header("Authorization", "Bearer " + account.accessToken())
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("mediaId", mediaId))))
                .build());
    }

}
