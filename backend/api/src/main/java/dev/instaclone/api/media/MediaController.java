package dev.instaclone.api.media;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/media", produces = MediaType.APPLICATION_JSON_VALUE)
public class MediaController {

    private final MediaService media;

    public MediaController(MediaService media) {
        this.media = media;
    }

    @PostMapping("/upload-urls")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Start an image upload: returns a presigned PUT URL valid for 15 minutes")
    @ApiResponse(responseCode = "201", description = "Upload URL issued; the media item is PENDING")
    @ApiResponse(responseCode = "400", description = "Unsupported type or size", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "429", description = "More than 60 uploads in an hour", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public UploadUrlResponse uploadUrl(@AuthenticationPrincipal Jwt jwt, @RequestBody UploadUrlRequest body) {
        MediaService.UploadTicket ticket = media.issueUpload(CurrentUser.id(jwt), body.contentType(), body.sizeBytes(),
                body.purpose());
        return new UploadUrlResponse(Long.toString(ticket.mediaId()), ticket.uploadUrl(), "PUT", ticket.headers(),
                ticket.expiresAt());
    }

    @PostMapping("/{mediaId}/confirm")
    @Operation(summary = "Confirm an upload after the PUT succeeded; idempotent")
    @ApiResponse(responseCode = "200", description = "The media item is UPLOADED")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such media item of yours", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "409", description = "Nothing uploaded yet", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "422", description = "Uploaded file does not match the declaration (deleted)", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public MediaResponse confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable String mediaId) {
        MediaService.MediaItem item = media.confirm(CurrentUser.id(jwt), parseId(mediaId));
        return new MediaResponse(Long.toString(item.id()), item.status(), item.contentType(), item.sizeBytes(), item.url());
    }

    /** Ids are strings on the wire; anything that is not a number cannot exist. */
    public static long parseId(String id) {
        if (id == null) {
            throw ApiProblem.mediaNotFound();
        }
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw ApiProblem.mediaNotFound();
        }
    }

    @Schema(name = "UploadUrlRequest", requiredProperties = {"contentType", "sizeBytes"})
    public record UploadUrlRequest(
            @Schema(allowableValues = {"image/jpeg", "image/png", "image/webp"}) String contentType,
            @Schema(description = "1 to 20,971,520 bytes") Long sizeBytes,
            @Schema(allowableValues = {"post", "avatar"}, nullable = true, description = "What the image is for, default post. "
                    + "Post images stay private until processed; avatars are served as uploaded.") String purpose) {
    }

    @Schema(name = "UploadUrlResponse", requiredProperties = {"mediaId", "uploadUrl", "method", "headers", "expiresAt"})
    public record UploadUrlResponse(
            String mediaId,
            String uploadUrl,
            String method,
            @Schema(description = "Headers to send with the PUT; browsers set Content-Length themselves") Map<String, String> headers,
            Instant expiresAt) {
    }

    @Schema(name = "Media", requiredProperties = {"id", "status", "contentType", "sizeBytes", "url"})
    public record MediaResponse(String id, String status, String contentType, Long sizeBytes,
            @Schema(nullable = true, description = "Public URL of an avatar upload; null for post images, which are "
                    + "private until processed") String url) {
    }
}
