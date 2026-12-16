package dev.instaclone.api.web;

import dev.instaclone.common.account.FieldError;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * An error the API reports as RFC 9457 problem details. {@code type} is a stable, relative URI
 * clients can switch on (e.g. {@code /problems/username-taken}).
 */
public class ApiProblem extends RuntimeException {

    private final HttpStatus status;
    private final URI type;
    private final String title;
    private final List<FieldError> fieldErrors;
    private final Duration retryAfter;

    private ApiProblem(HttpStatus status, String type, String title, String detail,
            List<FieldError> fieldErrors, Duration retryAfter) {
        super(detail, null, false, false);
        this.status = status;
        this.type = URI.create(type);
        this.title = title;
        this.fieldErrors = List.copyOf(fieldErrors);
        this.retryAfter = retryAfter;
    }

    public static ApiProblem validation(List<FieldError> errors) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "/problems/validation", "Invalid input",
                "One or more fields are invalid.", errors, null);
    }

    public static ApiProblem usernameTaken() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/username-taken", "Username taken",
                "This username is already taken.",
                List.of(new FieldError("username", "This username is already taken")), null);
    }

    public static ApiProblem emailTaken() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/email-taken", "Email already registered",
                "An account with this email already exists.",
                List.of(new FieldError("email", "An account with this email already exists")), null);
    }

    public static ApiProblem userNotFound() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "/problems/user-not-found", "User not found",
                "No user has this username.", List.of(), null);
    }

    public static ApiProblem postNotFound() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "/problems/post-not-found", "Post not found",
                "This post does not exist or was deleted.", List.of(), null);
    }

    public static ApiProblem notPostAuthor() {
        return new ApiProblem(HttpStatus.FORBIDDEN, "/problems/not-post-author", "Not your post",
                "Only the author can delete this post.", List.of(), null);
    }

    public static ApiProblem commentNotFound() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "/problems/comment-not-found", "Comment not found",
                "This comment does not exist or was deleted.", List.of(), null);
    }

    public static ApiProblem cannotDeleteComment() {
        return new ApiProblem(HttpStatus.FORBIDDEN, "/problems/cannot-delete-comment", "Not your comment",
                "Only the comment's author or the post's author can delete it.", List.of(), null);
    }

    public static ApiProblem mediaNotFound() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "/problems/media-not-found", "Media not found",
                "No media item with this id belongs to you.", List.of(), null);
    }

    public static ApiProblem uploadMissing() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/upload-missing", "Upload not found",
                "Nothing was uploaded for this media item yet. Upload the file, then confirm.", List.of(), null);
    }

    public static ApiProblem uploadMismatch() {
        return new ApiProblem(HttpStatus.UNPROCESSABLE_CONTENT, "/problems/upload-mismatch", "Upload does not match",
                "The uploaded file does not match the declared type or exceeds the size limit. It was deleted.",
                List.of(), null);
    }

    public static ApiProblem mediaNotUploaded() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/media-not-uploaded", "Media not uploaded",
                "This media item has not been uploaded and confirmed yet.", List.of(), null);
    }

    public static ApiProblem mediaInUse() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/media-in-use", "Media already in use",
                "This media item is already used by a post or an avatar.", List.of(), null);
    }

    public static ApiProblem mediaNotForAvatar() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/media-not-for-avatar", "Not an avatar upload",
                "This image was uploaded for a post. Upload avatars with purpose \"avatar\".", List.of(), null);
    }

    public static ApiProblem cannotFollowSelf() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "/problems/cannot-follow-self", "Cannot follow yourself",
                "You cannot follow your own account.", List.of(), null);
    }

    public static ApiProblem cannotMessageSelf() {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "/problems/cannot-message-self", "Cannot message yourself",
                "You cannot start a conversation with your own account.", List.of(), null);
    }

    public static ApiProblem conversationNotFound() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "/problems/conversation-not-found", "Conversation not found",
                "This conversation does not exist or you are not part of it.", List.of(), null);
    }

    public static ApiProblem clientMessageIdReused() {
        return new ApiProblem(HttpStatus.CONFLICT, "/problems/client-message-id-reused", "Message id already used",
                "You already used this clientMessageId for a message in another conversation.",
                List.of(new FieldError("clientMessageId", "Already used in another conversation")), null);
    }

    public static ApiProblem invalidCursor(String detail) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-cursor", "Invalid cursor", detail,
                List.of(), null);
    }

    public static ApiProblem invalidPageSize(String detail) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "/problems/invalid-page-size", "Invalid page size", detail,
                List.of(new FieldError("limit", detail)), null);
    }

    public static ApiProblem invalidCredentials() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED, "/problems/invalid-credentials", "Invalid credentials",
                "The username, email or password is incorrect.", List.of(), null);
    }

    public static ApiProblem invalidRefreshToken() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED, "/problems/invalid-refresh-token", "Session expired",
                "The session is no longer valid. Log in again.", List.of(), null);
    }

    public static ApiProblem invalidGoogleCredential() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED, "/problems/invalid-google-credential", "Google sign-in failed",
                "Google sign-in could not be verified. Try again.", List.of(), null);
    }

    public static ApiProblem googleLoginDisabled() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "/problems/google-login-disabled", "Google sign-in not available",
                "Google sign-in is not enabled on this server.", List.of(), null);
    }

    public static ApiProblem googleUnavailable() {
        return new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "/problems/google-unavailable", "Google unavailable",
                "Google sign-in is temporarily unavailable. Try again later.", List.of(), null);
    }

    public static ApiProblem missingRequestedWithHeader() {
        return new ApiProblem(HttpStatus.FORBIDDEN, "/problems/missing-header", "Missing header",
                "This request requires the header X-Requested-With: fetch.", List.of(), null);
    }

    public static ApiProblem rateLimited(Duration retryAfter) {
        return new ApiProblem(HttpStatus.TOO_MANY_REQUESTS, "/problems/rate-limited", "Too many requests",
                "Too many attempts. Try again later.", List.of(), retryAfter);
    }

    public HttpStatus status() {
        return status;
    }

    public URI type() {
        return type;
    }

    public String title() {
        return title;
    }

    public List<FieldError> fieldErrors() {
        return fieldErrors;
    }

    /** Only set for rate-limited responses. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
