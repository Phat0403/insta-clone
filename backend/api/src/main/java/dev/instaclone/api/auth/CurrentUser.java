package dev.instaclone.api.auth;

import dev.instaclone.api.web.ApiProblem;
import org.springframework.security.oauth2.jwt.Jwt;

/** Reads the account id from a validated access token ({@code sub} claim). */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static long id(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }

    /** The token is valid but its account no longer exists. */
    public static ApiProblem gone() {
        return ApiProblem.invalidCredentials();
    }
}
