package dev.instaclone.api.auth;

import dev.instaclone.api.ratelimit.RateLimiter;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sign-up, login, Google sign-in, refresh and logout. Each successful call returns a new {@link Session}. */
@Service
public class AuthService {

    static final String SIGNUP_IP = "signup-ip";
    static final String LOGIN_IP = "login-ip";
    static final String LOGIN_ID_FAIL = "login-id-fail";

    private final UserRepository users;
    private final GoogleIdTokenVerifier googleTokens;
    private final GoogleAccounts googleAccounts;
    private final RefreshTokenService refreshTokens;
    private final AccessTokenService accessTokens;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final IdGenerator ids;
    private final Clock clock;
    /** Compared against when the identifier matches no account, so both failures cost the same time. */
    private final String dummyHash;

    public AuthService(UserRepository users, GoogleIdTokenVerifier googleTokens, GoogleAccounts googleAccounts,
            RefreshTokenService refreshTokens, AccessTokenService accessTokens, PasswordEncoder passwordEncoder,
            RateLimiter rateLimiter, IdGenerator ids, Clock clock) {
        this.users = users;
        this.googleTokens = googleTokens;
        this.googleAccounts = googleAccounts;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.ids = ids;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("timing-equalizer-not-a-real-password");
    }

    @Transactional
    public Session signup(String rawUsername, String rawEmail, String password, String clientIp) {
        enforce(rateLimiter.consume(SIGNUP_IP, clientIp));

        String username = CredentialRules.normalizeUsername(rawUsername);
        String email = CredentialRules.normalizeEmail(rawEmail);
        List<FieldError> errors = CredentialRules.checkSignup(username, email, password);
        if (!errors.isEmpty()) {
            throw ApiProblem.validation(errors);
        }
        if (users.existsByUsername(username)) {
            throw ApiProblem.usernameTaken();
        }
        if (users.existsByEmail(email)) {
            throw ApiProblem.emailTaken();
        }

        User user = new User(ids.next(), username, email, passwordEncoder.encode(password), clock.instant());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent sign-up for the same username or email.
            throw String.valueOf(e.getMostSpecificCause().getMessage()).contains("uq_users_email")
                    ? ApiProblem.emailTaken()
                    : ApiProblem.usernameTaken();
        }
        return startSession(user);
    }

    public Session login(String rawIdentifier, String password, String clientIp) {
        enforce(rateLimiter.consume(LOGIN_IP, clientIp));
        String identifier = CredentialRules.normalizeEmail(rawIdentifier);
        enforce(rateLimiter.check(LOGIN_ID_FAIL, identifier));

        Optional<User> user = identifier.contains("@") ? users.findByEmail(identifier) : users.findByUsername(identifier);
        String presented = password == null ? "" : password;
        // Unknown accounts and accounts without a password (Google sign-in) still pay one Argon2
        // verification, against the dummy hash; its result never counts for them.
        String hash = user.map(User::getPasswordHash).orElse(null);
        boolean matches = passwordEncoder.matches(presented, hash == null ? dummyHash : hash) && hash != null;
        if (!matches) {
            rateLimiter.record(LOGIN_ID_FAIL, identifier);
            throw ApiProblem.invalidCredentials();
        }
        User account = user.get();
        if (passwordEncoder.upgradeEncoding(account.getPasswordHash())) {
            account.changePasswordHash(passwordEncoder.encode(presented), clock.instant());
            users.save(account);
        }
        return startSession(account);
    }

    /**
     * Signs in with a Google ID token, linking or creating the account. Counts toward the per-IP
     * login limit before anything else, so a flood is refused without verifying tokens.
     */
    public Session loginWithGoogle(String credential, String clientIp) {
        enforce(rateLimiter.consume(LOGIN_IP, clientIp));
        return startSession(googleAccounts.findOrCreate(googleTokens.verify(credential)));
    }

    public Session refresh(String rawRefreshToken) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken)
                .orElseThrow(ApiProblem::invalidRefreshToken);
        User user = users.findById(rotation.userId()).orElseThrow(ApiProblem::invalidRefreshToken);
        return new Session(accessTokens.issue(user.getId()), rotation.newRawToken(), user);
    }

    public void logout(String rawRefreshToken) {
        refreshTokens.revokeFamilyOf(rawRefreshToken);
    }

    private Session startSession(User user) {
        return new Session(accessTokens.issue(user.getId()), refreshTokens.startFamily(user.getId()), user);
    }

    private static void enforce(RateLimiter.Decision decision) {
        if (!decision.allowed()) {
            throw ApiProblem.rateLimited(decision.retryAfter());
        }
    }

    public record Session(AccessTokenService.AccessToken accessToken, String refreshToken, User user) {
    }
}
