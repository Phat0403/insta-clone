package dev.instaclone.api.media;

import dev.instaclone.common.storage.MediaKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.instaclone.api.ApiIntegrationTest;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedMinio;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.JsonNode;

class MediaIT extends ApiIntegrationTest {

    static final byte[] JPEG = "fake jpeg bytes: type is trusted in tier 1".getBytes();

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    S3Presigner presigner;

    @Autowired
    MediaService mediaService;

    @Test
    void issuesAPresignedUploadForAPendingMediaItem() {
        TestAccount ana = signup();

        HttpResponse<String> response = requestUpload(ana, "image/jpeg", 2_000_000L);

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode body = json(response);
        assertThat(body.get("mediaId").isString()).isTrue();
        assertThat(body.get("method").asString()).isEqualTo("PUT");
        assertThat(body.get("uploadUrl").asString()).contains("X-Amz-Expires=900").contains("originals/");
        assertThat(body.get("headers").get("Content-Type").asString()).isEqualTo("image/jpeg");
        assertThat(body.get("headers").get("Cache-Control").asString()).contains("immutable");
        assertThat(Instant.parse(body.get("expiresAt").asString()))
                .isBetween(Instant.now().plus(Duration.ofMinutes(14)), Instant.now().plus(Duration.ofMinutes(16)));
        assertThat(jdbc.queryForMap("select status, owner_id from media where id = ?", mediaId(body)))
                .containsEntry("status", "PENDING")
                .containsEntry("owner_id", Long.parseLong(ana.id()));
    }

    @Test
    void rejectsUnsupportedTypesAndSizesWithoutCreatingMedia() {
        TestAccount ana = signup();

        HttpResponse<String> gif = requestUpload(ana, "image/gif", 1000L);
        HttpResponse<String> tooBig = requestUpload(ana, "image/png", 20_971_521L);
        HttpResponse<String> empty = requestUpload(ana, "image/png", 0L);

        assertProblem(gif, 400, "/problems/validation");
        assertThat(json(gif).get("errors").get(0).get("field").asString()).isEqualTo("contentType");
        assertThat(json(tooBig).get("errors").get(0).get("field").asString()).isEqualTo("sizeBytes");
        assertProblem(empty, 400, "/problems/validation");
        assertThat(mediaCount(ana)).isZero();
        assertThat(requestUpload(ana, "image/webp", 20_971_520L).statusCode()).as("upper bound allowed").isEqualTo(201);
    }

    @Test
    void anonymousRequestsAreRejected() {
        assertProblem(post("/api/v1/media/upload-urls", Map.of("contentType", "image/jpeg", "sizeBytes", 10)), 401,
                "/problems/unauthenticated");
    }

    @Test
    void avatarUploadConfirmAndPublicDelivery() {
        TestAccount ana = signup();
        JsonNode ticket = json(requestUpload(ana, "image/jpeg", (long) JPEG.length, "avatar"));

        assertThat(put(ticket, "image/jpeg", JPEG).statusCode()).isEqualTo(200);
        HttpResponse<String> confirmed = confirm(ana, ticket.get("mediaId").asString());

        assertThat(confirmed.statusCode()).isEqualTo(200);
        JsonNode media = json(confirmed);
        assertThat(media.get("status").asString()).isEqualTo("UPLOADED");
        assertThat(media.get("sizeBytes").asLong()).isEqualTo(JPEG.length);
        HttpResponse<String> served = Http.get(media.get("url").asString());
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.headers().firstValue("Content-Type")).hasValue("image/jpeg");
        assertThat(served.headers().firstValue("Cache-Control")).hasValue("public, max-age=31536000, immutable");
        assertThat(served.body()).isEqualTo(new String(JPEG));

        HttpResponse<String> again = confirm(ana, ticket.get("mediaId").asString());
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json(again)).isEqualTo(media);
    }

    @Test
    void postUploadsArePrivate() {
        TestAccount ana = signup();
        JsonNode ticket = json(requestUpload(ana, "image/jpeg", (long) JPEG.length));
        assertThat(put(ticket, "image/jpeg", JPEG).statusCode()).isEqualTo(200);

        JsonNode media = json(confirm(ana, ticket.get("mediaId").asString()));

        assertThat(media.get("status").asString()).isEqualTo("UPLOADED");
        assertThat(media.get("url").isNull()).isTrue();
        String key = "originals/" + ticket.get("mediaId").asString();
        assertThat(Http.get(SharedMinio.MINIO.getS3URL() + "/" + SharedMinio.UPLOADS_BUCKET + "/" + key).statusCode())
                .as("unsigned GET of the original").isEqualTo(403);
        assertThat(Http.get(SharedMinio.MINIO.getS3URL() + "/" + SharedMinio.BUCKET + "/" + key).statusCode())
                .as("nothing in the public bucket").isIn(403, 404);
        assertThat(jdbc.queryForObject("select original_bucket from media where id = ?", String.class, mediaId(ticket)))
                .isEqualTo("uploads");
    }

    @Test
    void unknownPurposeIsRejected() {
        TestAccount ana = signup();

        HttpResponse<String> response = requestUpload(ana, "image/jpeg", 10L, "story");

        assertProblem(response, 400, "/problems/validation");
        assertThat(json(response).get("errors").get(0).get("field").asString()).isEqualTo("purpose");
        assertThat(mediaCount(ana)).isZero();
    }

    @Test
    void storageRefusesADifferentContentTypeOrSize() {
        TestAccount ana = signup();
        JsonNode ticket = json(requestUpload(ana, "image/jpeg", (long) JPEG.length));

        assertThat(put(ticket, "image/png", JPEG).statusCode()).isEqualTo(403);
        assertThat(put(ticket, "image/jpeg", new byte[JPEG.length + 1]).statusCode()).isEqualTo(403);
        assertProblem(confirm(ana, ticket.get("mediaId").asString()), 409, "/problems/upload-missing");
    }

    @Test
    void storageRefusesAnExpiredUrlAndTheMediaStaysPending() throws InterruptedException {
        TestAccount ana = signup();
        String mediaId = json(requestUpload(ana, "image/jpeg", (long) JPEG.length)).get("mediaId").asString();
        // The same signed request the API issues, but valid for one second.
        var shortLived = presigner.presignPutObject(presign -> presign.signatureDuration(Duration.ofSeconds(1))
                .putObjectRequest(PutObjectRequest.builder().bucket(SharedMinio.UPLOADS_BUCKET).key("originals/" + mediaId)
                        .contentType("image/jpeg").contentLength((long) JPEG.length)
                        .cacheControl(MediaKeys.CACHE_CONTROL).build()));
        // Real wait: expiry is enforced by MinIO's own clock, which the test cannot control.
        Thread.sleep(2_000);

        HttpResponse<String> response = Http.send(HttpRequest.newBuilder(URI.create(shortLived.url().toString()))
                .header("Content-Type", "image/jpeg")
                .header("Cache-Control", MediaKeys.CACHE_CONTROL)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(JPEG))
                .build());

        assertThat(response.statusCode()).isEqualTo(403);
        assertProblem(confirm(ana, mediaId), 409, "/problems/upload-missing");
        assertThat(status(mediaId)).isEqualTo("PENDING");
    }

    @Test
    void mismatchingObjectIsDeletedAndTheMediaStaysPending() {
        TestAccount ana = signup();
        String mediaId = json(requestUpload(ana, "image/jpeg", 10L)).get("mediaId").asString();
        try (S3Client admin = SharedMinio.client()) {
            admin.putObject(request -> request.bucket(SharedMinio.UPLOADS_BUCKET).key("originals/" + mediaId)
                            .contentType("text/html"),
                    RequestBody.fromString("<script>alert(1)</script>"));

            assertProblem(confirm(ana, mediaId), 422, "/problems/upload-mismatch");

            assertThat(admin.listObjectsV2(request -> request.bucket(SharedMinio.UPLOADS_BUCKET).prefix("originals/" + mediaId))
                    .contents()).isEmpty();
        }
        assertThat(status(mediaId)).isEqualTo("PENDING");
    }

    @Test
    void otherUsersMediaAndUnknownIdsAreNotFound() {
        TestAccount ana = signup();
        TestAccount bob = signup();
        JsonNode ticket = json(requestUpload(ana, "image/jpeg", (long) JPEG.length));
        put(ticket, "image/jpeg", JPEG);

        assertProblem(confirm(bob, ticket.get("mediaId").asString()), 404, "/problems/media-not-found");
        assertProblem(confirm(bob, "not-a-number"), 404, "/problems/media-not-found");
        assertThat(status(ticket.get("mediaId").asString())).isEqualTo("PENDING");
    }

    @Test
    void sixtyFirstUploadUrlWithinAnHourIsThrottled() {
        TestAccount ana = signup();
        for (int i = 0; i < 60; i++) {
            assertThat(requestUpload(ana, "image/jpeg", 100L).statusCode()).isEqualTo(201);
        }

        HttpResponse<String> response = requestUpload(ana, "image/jpeg", 100L);

        assertProblem(response, 429, "/problems/rate-limited");
        assertThat(response.headers().firstValue("Retry-After")).isPresent();
        assertThat(mediaCount(ana)).isEqualTo(60);
    }

    @Test
    void attachAvatarMapsEveryRefusalToTheRightProblem() {
        TestAccount ana = signup();
        long ownerId = Long.parseLong(ana.id());
        long pending = mediaId(json(requestUpload(ana, "image/jpeg", 10L, "avatar")));
        long uploaded = uploadAvatarAndConfirm(ana);
        long postImage = uploadAndConfirm(ana);

        assertProblemType(() -> mediaService.attachAvatar(ownerId, pending), "/problems/media-not-uploaded");
        assertProblemType(() -> mediaService.attachAvatar(Long.parseLong(signup().id()), uploaded),
                "/problems/media-not-found");
        assertProblemType(() -> mediaService.attachAvatar(ownerId, postImage), "/problems/media-not-for-avatar");
        mediaService.attachAvatar(ownerId, uploaded);
        assertProblemType(() -> mediaService.attachAvatar(ownerId, uploaded), "/problems/media-in-use");
    }

    HttpResponse<String> requestUpload(TestAccount account, String contentType, Long size) {
        return post("/api/v1/media/upload-urls", Map.of("contentType", contentType, "sizeBytes", size),
                "Authorization", "Bearer " + account.accessToken());
    }

    HttpResponse<String> requestUpload(TestAccount account, String contentType, Long size, String purpose) {
        return post("/api/v1/media/upload-urls", Map.of("contentType", contentType, "sizeBytes", size, "purpose", purpose),
                "Authorization", "Bearer " + account.accessToken());
    }

    HttpResponse<String> confirm(TestAccount account, String mediaId) {
        return post("/api/v1/media/" + mediaId + "/confirm", null, "Authorization", "Bearer " + account.accessToken());
    }

    static HttpResponse<String> put(JsonNode ticket, String contentType, byte[] body) {
        return Http.send(HttpRequest.newBuilder(URI.create(ticket.get("uploadUrl").asString()))
                .header("Content-Type", contentType)
                .header("Cache-Control", ticket.get("headers").get("Cache-Control").asString())
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                .build());
    }

    private String status(String mediaId) {
        return jdbc.queryForObject("select status from media where id = ?", String.class, Long.parseLong(mediaId));
    }

    private int mediaCount(TestAccount account) {
        return jdbc.queryForObject("select count(*) from media where owner_id = ?", Integer.class, Long.parseLong(account.id()));
    }

    private static long mediaId(JsonNode ticket) {
        return Long.parseLong(ticket.get("mediaId").asString());
    }

    private static void assertProblemType(Runnable call, String type) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiProblem.class,
                problem -> assertThat(problem.type().toString()).isEqualTo(type));
    }
}
