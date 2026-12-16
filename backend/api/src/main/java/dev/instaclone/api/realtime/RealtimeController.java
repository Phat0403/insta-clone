package dev.instaclone.api.realtime;

import dev.instaclone.api.auth.CurrentUser;
import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class RealtimeController {

    private final RealtimeTicketService tickets;

    public RealtimeController(RealtimeTicketService tickets) {
        this.tickets = tickets;
    }

    @PostMapping("/realtime/ticket")
    @Operation(summary = "A single-use ticket for opening the realtime socket: GET /api/v1/realtime?ticket=... (WebSocket)")
    @ApiResponse(responseCode = "200", description = "The ticket; redeem it within expiresIn seconds")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public TicketResponse ticket(@AuthenticationPrincipal Jwt jwt) {
        RealtimeTicketService.Ticket ticket = tickets.issue(CurrentUser.id(jwt));
        return new TicketResponse(ticket.ticket(), ticket.expiresIn());
    }

    @Schema(name = "RealtimeTicket", requiredProperties = {"ticket", "expiresIn"})
    public record TicketResponse(
            @Schema(description = "Opaque; valid for one connection attempt") String ticket,
            @Schema(description = "Seconds until the ticket expires") long expiresIn) {
    }
}
