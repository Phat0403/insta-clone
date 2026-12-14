package dev.instaclone.api.profile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.Map;
import dev.instaclone.common.test.Http;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ProfileIT extends ApiIntegrationTest {

    @Test
    void newAccountHasZeroCountsAndNoTexts() {
        TestAccount ana = signup();

        JsonNode profile = json(getAuthenticated("/api/v1/users/" + ana.username(), signup().accessToken()));

        assertThat(profile.get("id").isString()).isTrue();
        assertThat(profile.get("id").asString()).isEqualTo(ana.id());
        assertThat(profile.get("username").asString()).isEqualTo(ana.username());
        assertThat(profile.get("displayName").isNull()).isTrue();
        assertThat(profile.get("bio").isNull()).isTrue();
        assertThat(profile.get("postCount").asInt()).isZero();
        assertThat(profile.get("followerCount").asInt()).isZero();
        assertThat(profile.get("followingCount").asInt()).isZero();
    }

    @Test
    void lookupIsCaseInsensitive() {
        TestAccount ana = signup();

        HttpResponse<String> response = getAuthenticated("/api/v1/users/" + ana.username().toUpperCase(),
                signup().accessToken());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("username").asString()).isEqualTo(ana.username());
    }

    @Test
    void unknownAndImpossibleUsernamesAreNotFound() {
        String token = signup().accessToken();

        assertProblem(getAuthenticated("/api/v1/users/nobody_here_" + uniqueUsername(), token), 404,
                "/problems/user-not-found");
        assertProblem(getAuthenticated("/api/v1/users/no-such-user", token), 404, "/problems/user-not-found");
    }

    @Test
    void readingAProfileRequiresAToken() {
        assertProblem(get("/api/v1/users/" + signup().username()), 401, "/problems/unauthenticated");
    }

    @Test
    void updatingOnlyTheDisplayNameKeepsTheBio() {
        TestAccount ana = signup();
        patch(ana, Map.of("bio", "Hi"));

        HttpResponse<String> response = patch(ana, Map.of("displayName", "  Ana Nguyen  "));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("displayName").asString()).isEqualTo("Ana Nguyen");
        assertThat(json(response).get("bio").asString()).isEqualTo("Hi");
        JsonNode seenByBob = json(getAuthenticated("/api/v1/users/" + ana.username(), signup().accessToken()));
        assertThat(seenByBob.get("displayName").asString()).isEqualTo("Ana Nguyen");
    }

    @Test
    void emptyOrNullClearsAField() {
        TestAccount ana = signup();
        patch(ana, Map.of("displayName", "Ana", "bio", "Hi"));

        Map<String, Object> body = new HashMap<>();
        body.put("bio", "");
        body.put("displayName", null);
        JsonNode profile = json(patch(ana, body));

        assertThat(profile.get("bio").isNull()).isTrue();
        assertThat(profile.get("displayName").isNull()).isTrue();
    }

    @Test
    void multiLineBioKeepsItsLineBreak() {
        TestAccount ana = signup();

        JsonNode profile = json(patch(ana, Map.of("bio", "Photographer in Saigon\r\nCoffee first")));

        assertThat(profile.get("bio").asString()).isEqualTo("Photographer in Saigon\nCoffee first");
    }

    @Test
    void invalidFieldsAreRejectedAndNothingChanges() {
        TestAccount ana = signup();
        patch(ana, Map.of("displayName", "Ana", "bio", "Hi"));

        HttpResponse<String> response = patch(ana, Map.of("displayName", "x".repeat(51), "bio", "y".repeat(151)));

        assertProblem(response, 400, "/problems/validation");
        assertThat(json(response).get("errors").valueStream().map(e -> e.get("field").asString()))
                .containsExactlyInAnyOrder("displayName", "bio");
        JsonNode unchanged = json(getAuthenticated("/api/v1/users/" + ana.username(), ana.accessToken()));
        assertThat(unchanged.get("displayName").asString()).isEqualTo("Ana");
        assertThat(unchanged.get("bio").asString()).isEqualTo("Hi");
    }

    @Test
    void lineBreakInDisplayNameIsRejected() {
        HttpResponse<String> response = patch(signup(), Map.of("displayName", "Ana\nNguyen"));

        assertProblem(response, 400, "/problems/validation");
        assertThat(json(response).get("errors").get(0).get("field").asString()).isEqualTo("displayName");
    }

    @Test
    void nonStringFieldIsRejected() {
        assertProblem(patch(signup(), Map.of("bio", 42)), 400, "/problems/validation");
    }

    @Test
    void anUpdateOnlyEverChangesTheCallersProfile() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        patch(ana, Map.of("bio", "ana's bio"));

        patch(bob, Map.of("bio", "bob's bio", "username", ana.username(), "id", ana.id()));

        assertThat(json(getAuthenticated("/api/v1/users/" + ana.username(), bob.accessToken())).get("bio").asString())
                .isEqualTo("ana's bio");
        assertThat(json(getAuthenticated("/api/v1/users/" + bob.username(), bob.accessToken())).get("bio").asString())
                .isEqualTo("bob's bio");
    }

    @Test
    void updatingRequiresAToken() {
        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/me/profile")))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"bio\":\"x\"}"))
                .build());

        assertProblem(response, 401, "/problems/unauthenticated");
    }

    private HttpResponse<String> patch(TestAccount account, Map<String, ?> body) {
        return Http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/me/profile")))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + account.accessToken())
                .method("PATCH", HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build());
    }
}
