package dev.instaclone.api.message;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.page.KeysetCursor;
import dev.instaclone.common.page.PageSize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Direct messages: 1-to-1 conversations, their messages, requests and read receipts. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class ConversationController {

    private final ConversationService conversations;
    private final MessageService messages;

    public ConversationController(ConversationService conversations, MessageService messages) {
        this.conversations = conversations;
        this.messages = messages;
    }

    @PostMapping(path = "/conversations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Your conversation with a user, created if you have none yet")
    @ApiResponse(responseCode = "200", description = "The existing conversation")
    @ApiResponse(responseCode = "201", description = "A new conversation; it is listed once it has a message")
    @ApiResponse(responseCode = "400", description = "That is your own username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No user has this username", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<ConversationView> open(@AuthenticationPrincipal Jwt jwt, @RequestBody OpenConversationRequest body) {
        ConversationService.Opened opened = conversations.open(CurrentUser.id(jwt), body.username());
        return ResponseEntity.status(opened.created() ? HttpStatus.CREATED : HttpStatus.OK).body(opened.conversation());
    }

    @GetMapping("/conversations")
    @Operation(summary = "Your conversations in one folder, most recent activity first")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Unknown folder, invalid cursor or limit", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ConversationPageResponse list(@AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "inbox (default) or requests", schema = @Schema(allowableValues = {"inbox", "requests"}))
            @RequestParam(required = false) String folder,
            @Parameter(description = "nextCursor of the previous page") @RequestParam(required = false) String cursor,
            @Parameter(description = "1 to 50, default 20") @RequestParam(required = false) Integer limit) {
        ConversationService.ConversationPage page = conversations.list(CurrentUser.id(jwt), folder(folder),
                KeysetCursor.decodeTsidOrNull(cursor), PageSize.resolve(limit));
        return new ConversationPageResponse(page.items(), page.nextCursor());
    }

    @GetMapping("/conversations/{conversationId}")
    @Operation(summary = "One of your conversations")
    @ApiResponse(responseCode = "200", description = "The conversation")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such conversation, or you are not part of it", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ConversationView get(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId) {
        return conversations.get(CurrentUser.id(jwt), parseId(conversationId));
    }

    @GetMapping("/conversations/{conversationId}/messages")
    @Operation(summary = "A conversation's messages, newest first")
    @ApiResponse(responseCode = "200", description = "One page")
    @ApiResponse(responseCode = "400", description = "Invalid cursor or limit", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such conversation, or you are not part of it", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public MessagePageResponse messages(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId,
            @Parameter(description = "nextCursor of the previous page: older messages") @RequestParam(required = false) String before,
            @Parameter(description = "1 to 100, default 30") @RequestParam(required = false) Integer limit) {
        MessageService.MessagePage page = messages.list(CurrentUser.id(jwt), parseId(conversationId),
                KeysetCursor.decodeTsidOrNull(before),
                PageSize.resolve(limit, MessageService.DEFAULT_PAGE, MessageService.MAX_PAGE));
        return new MessagePageResponse(page.items(), page.nextCursor());
    }

    @PostMapping(path = "/conversations/{conversationId}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Send text or share a post; repeating a clientMessageId returns the original message")
    @ApiResponse(responseCode = "200", description = "Already sent with this clientMessageId: the original message")
    @ApiResponse(responseCode = "201", description = "The new message")
    @ApiResponse(responseCode = "400", description = "Missing or invalid clientMessageId, neither or both of text and postId, blank or too long text", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such conversation (or not yours), or the shared post does not exist or is not published", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "409", description = "This clientMessageId was used in another conversation", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "429", description = "Too many messages; see Retry-After", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<MessageView> send(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId,
            @RequestBody SendMessageRequest body) {
        MessageService.Sent sent = messages.send(CurrentUser.id(jwt), parseId(conversationId), body.clientMessageId(),
                body.text(), body.postId());
        return ResponseEntity.status(sent.created() ? HttpStatus.CREATED : HttpStatus.OK).body(sent.message());
    }

    @PostMapping(path = "/conversations/{conversationId}/accept")
    @Operation(summary = "Accept a message request: the conversation moves to your inbox (idempotent)")
    @ApiResponse(responseCode = "204", description = "In your inbox")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such conversation, or you are not part of it", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<Void> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId) {
        conversations.accept(CurrentUser.id(jwt), parseId(conversationId));
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/conversations/{conversationId}/read", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Mark the conversation read up to a message; an older message than the current position changes nothing")
    @ApiResponse(responseCode = "204", description = "Read position updated (or already further)")
    @ApiResponse(responseCode = "400", description = "The message is not in this conversation", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "No such conversation, or you are not part of it", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<Void> read(@AuthenticationPrincipal Jwt jwt, @PathVariable String conversationId,
            @RequestBody MarkReadRequest body) {
        long messageId;
        try {
            messageId = Long.parseLong(body.messageId() == null ? "" : body.messageId());
        } catch (NumberFormatException e) {
            throw ApiProblem.validation(List.of(new FieldError("messageId", "No such message in this conversation")));
        }
        conversations.markRead(CurrentUser.id(jwt), parseId(conversationId), messageId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/unread")
    @Operation(summary = "How many of your conversations have unread messages, per folder")
    @ApiResponse(responseCode = "200", description = "The counts")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public UnreadResponse unread(@AuthenticationPrincipal Jwt jwt) {
        ConversationService.UnreadCounts counts = conversations.unread(CurrentUser.id(jwt));
        return new UnreadResponse(counts.inbox(), counts.requests());
    }

    /** A conversation id from the path; anything that is not a number cannot be one, so 404. */
    private static long parseId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw ApiProblem.conversationNotFound();
        }
    }

    private static String folder(String raw) {
        if (raw == null || raw.isBlank()) {
            return ConversationView.INBOX;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "inbox" -> ConversationView.INBOX;
            case "requests" -> ConversationView.REQUESTS;
            default -> throw ApiProblem.validation(List.of(new FieldError("folder", "Use inbox or requests")));
        };
    }

    @Schema(name = "OpenConversationRequest", requiredProperties = "username")
    public record OpenConversationRequest(String username) {
    }

    @Schema(name = "SendMessageRequest", requiredProperties = "clientMessageId")
    public record SendMessageRequest(
            @Schema(format = "uuid", description = "Generated by the client per message; a retry reuses it") String clientMessageId,
            @Schema(nullable = true, description = "1 to 1000 characters after trimming; exactly one of text and postId") String text,
            @Schema(nullable = true, description = "A published post to share; exactly one of text and postId") String postId) {
    }

    @Schema(name = "MarkReadRequest", requiredProperties = "messageId")
    public record MarkReadRequest(String messageId) {
    }

    @Schema(name = "ConversationPage", requiredProperties = {"items", "nextCursor"})
    public record ConversationPageResponse(List<ConversationView> items,
            @Schema(nullable = true, description = "null on the last page") String nextCursor) {
    }

    @Schema(name = "MessagePage", requiredProperties = {"items", "nextCursor"})
    public record MessagePageResponse(List<MessageView> items,
            @Schema(nullable = true, description = "null on the last page") String nextCursor) {
    }

    @Schema(name = "UnreadCounts", requiredProperties = {"inbox", "requests"})
    public record UnreadResponse(
            @Schema(description = "Inbox conversations with unread messages") int inbox,
            @Schema(description = "Requests with unread messages") int requests) {
    }
}
