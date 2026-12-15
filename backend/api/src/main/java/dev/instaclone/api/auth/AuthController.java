package dev.instaclone.api.auth;

import dev.instaclone.api.auth.AuthDtos.AccountSummary;
import dev.instaclone.api.auth.AuthDtos.AuthResponse;
import dev.instaclone.api.auth.AuthDtos.GoogleLoginRequest;
import dev.instaclone.api.auth.AuthDtos.LoginRequest;
import dev.instaclone.api.auth.AuthDtos.RefreshRequest;
import dev.instaclone.api.auth.AuthDtos.SignupRequest;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.api.web.ProblemSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Web clients get the refresh token in an HttpOnly cookie scoped to {@code /api/v1/auth}; clients
 * sending {@code X-Client-Platform: mobile} get it in the body instead. Web refresh and logout must
 * also send {@code X-Requested-With: fetch}, which forces a CORS preflight a foreign site cannot pass.
 */
@RestController
@RequestMapping(path = "/api/v1/auth", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirements
public class AuthController {

    static final String REFRESH_COOKIE = "refresh_token";
    static final String COOKIE_PATH = "/api/v1/auth";
    static final String PLATFORM_HEADER = "X-Client-Platform";
    static final String REQUESTED_WITH_HEADER = "X-Requested-With";

    private final AuthService auth;
    private final AuthProperties properties;

    public AuthController(AuthService auth, AuthProperties properties) {
        this.auth = auth;
        this.properties = properties;
    }

    @PostMapping("/signup")
    @Operation(summary = "Create an account and start a session")
    @Parameter(name = PLATFORM_HEADER, in = ParameterIn.HEADER, description = "`mobile` returns the refresh token in the body")
    @ApiResponse(responseCode = "201", description = "Account created")
    @ApiResponse(responseCode = "400", description = "Invalid fields", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "409", description = "Username or email taken", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "429", description = "Too many sign-ups from this address", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<AuthResponse> signup(@RequestBody SignupRequest body, HttpServletRequest request) {
        AuthService.Session session = auth.signup(body.username(), body.email(), body.password(), request.getRemoteAddr());
        return sessionResponse(HttpStatus.CREATED, session, isMobile(request));
    }

    @PostMapping("/login")
    @Operation(summary = "Log in with a username or email and a password")
    @Parameter(name = PLATFORM_HEADER, in = ParameterIn.HEADER, description = "`mobile` returns the refresh token in the body")
    @ApiResponse(responseCode = "200", description = "Logged in")
    @ApiResponse(responseCode = "401", description = "Invalid credentials", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "429", description = "Too many attempts", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<AuthResponse> login(@RequestBody LoginRequest body, HttpServletRequest request) {
        AuthService.Session session = auth.login(body.identifier(), body.password(), request.getRemoteAddr());
        return sessionResponse(HttpStatus.OK, session, isMobile(request));
    }

    @PostMapping("/google")
    @Operation(summary = "Sign in with a Google ID token; links an account with the same email or creates one")
    @Parameter(name = PLATFORM_HEADER, in = ParameterIn.HEADER, description = "`mobile` returns the refresh token in the body")
    @ApiResponse(responseCode = "200", description = "Signed in")
    @ApiResponse(responseCode = "401", description = "Google ID token invalid, expired, for another client or without a verified email", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "404", description = "Google sign-in is not configured on this server", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "429", description = "Too many attempts", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "503", description = "Google's signing keys could not be fetched", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<AuthResponse> google(@RequestBody GoogleLoginRequest body, HttpServletRequest request) {
        AuthService.Session session = auth.loginWithGoogle(body.credential(), request.getRemoteAddr());
        return sessionResponse(HttpStatus.OK, session, isMobile(request));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate the refresh token and get a new access token")
    @Parameter(name = PLATFORM_HEADER, in = ParameterIn.HEADER, description = "`mobile` reads and returns the refresh token in the body")
    @Parameter(name = REQUESTED_WITH_HEADER, in = ParameterIn.HEADER, description = "Required for web clients: `fetch`")
    @ApiResponse(responseCode = "200", description = "New tokens issued")
    @ApiResponse(responseCode = "401", description = "Refresh token unknown, expired, revoked or reused", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    @ApiResponse(responseCode = "403", description = "Web request without X-Requested-With", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String cookieToken,
            @RequestBody(required = false) RefreshRequest body,
            @RequestHeader(name = REQUESTED_WITH_HEADER, required = false) String requestedWith,
            HttpServletRequest request) {
        boolean mobile = isMobile(request);
        String presented = mobile ? (body == null ? null : body.refreshToken()) : requireFetch(requestedWith, cookieToken);
        return sessionResponse(HttpStatus.OK, auth.refresh(presented), mobile);
    }

    @PostMapping("/logout")
    @Operation(summary = "End the session of the presented refresh token")
    @Parameter(name = PLATFORM_HEADER, in = ParameterIn.HEADER, description = "`mobile` reads the refresh token from the body")
    @Parameter(name = REQUESTED_WITH_HEADER, in = ParameterIn.HEADER, description = "Required for web clients: `fetch`")
    @ApiResponse(responseCode = "204", description = "Logged out (also when there was no session)")
    @ApiResponse(responseCode = "403", description = "Web request without X-Requested-With", content = @Content(mediaType = ProblemSchema.MEDIA_TYPE, schema = @Schema(implementation = ProblemSchema.class)))
    public ResponseEntity<Void> logout(
            @CookieValue(name = REFRESH_COOKIE, required = false) String cookieToken,
            @RequestBody(required = false) RefreshRequest body,
            @RequestHeader(name = REQUESTED_WITH_HEADER, required = false) String requestedWith,
            HttpServletRequest request) {
        if (isMobile(request)) {
            auth.logout(body == null ? null : body.refreshToken());
            return ResponseEntity.noContent().build();
        }
        auth.logout(requireFetch(requestedWith, cookieToken));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, refreshCookie("", 0).toString()).build();
    }

    private ResponseEntity<AuthResponse> sessionResponse(HttpStatus status, AuthService.Session session, boolean mobile) {
        AuthResponse body = new AuthResponse(
                session.accessToken().value(),
                session.accessToken().expiresInSeconds(),
                mobile ? session.refreshToken() : null,
                AccountSummary.of(session.user()));
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (!mobile) {
            response.header(HttpHeaders.SET_COOKIE,
                    refreshCookie(session.refreshToken(), properties.refreshTokenTtl().toSeconds()).toString());
        }
        return response.body(body);
    }

    private static ResponseCookie refreshCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(maxAgeSeconds)
                .build();
    }

    private static String requireFetch(String requestedWith, String cookieToken) {
        if (!"fetch".equals(requestedWith)) {
            throw ApiProblem.missingRequestedWithHeader();
        }
        return cookieToken;
    }

    private static boolean isMobile(HttpServletRequest request) {
        return "mobile".equalsIgnoreCase(request.getHeader(PLATFORM_HEADER));
    }
}
