package dev.instaclone.api.profile;

import dev.instaclone.api.auth.User;
import dev.instaclone.api.media.MediaProperties;
import dev.instaclone.api.profile.ProfileDtos.ProfileResponse;
import dev.instaclone.api.auth.UserRepository;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.CredentialRules;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.account.ProfileText;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProfileService {

    private final UserRepository users;
    private final MediaProperties media;
    private final Clock clock;

    public ProfileService(UserRepository users, MediaProperties media, Clock clock) {
        this.users = users;
        this.media = media;
        this.clock = clock;
    }

    public ProfileResponse toResponse(User user, boolean followedByMe) {
        Long avatar = user.getAvatarMediaId();
        return ProfileResponse.of(user, followedByMe, avatar == null ? null : media.publicUrl(avatar));
    }

    @Transactional(readOnly = true)
    public ProfileResponse ownProfile(long userId) {
        return toResponse(users.findById(userId).orElseThrow(ApiProblem::invalidCredentials), false);
    }

    @Transactional(readOnly = true)
    public User byUsername(String rawUsername) {
        String username = CredentialRules.normalizeUsername(rawUsername);
        if (!CredentialRules.isWellFormedUsername(username)) {
            throw ApiProblem.userNotFound();
        }
        return users.findByUsername(username).orElseThrow(ApiProblem::userNotFound);
    }

    /**
     * Applies the fields that are present ({@code null} argument = field omitted). All fields are
     * validated before anything changes, so an invalid request leaves the profile untouched.
     */
    @Transactional
    public User update(long userId, Change displayName, Change bio) {
        List<FieldError> errors = new ArrayList<>(2);
        ProfileText.Result name = displayName == null ? null : ProfileText.displayName(displayName.value());
        ProfileText.Result text = bio == null ? null : ProfileText.bio(bio.value());
        if (name != null) {
            name.errorIfAny().ifPresent(errors::add);
        }
        if (text != null) {
            text.errorIfAny().ifPresent(errors::add);
        }
        if (!errors.isEmpty()) {
            throw ApiProblem.validation(errors);
        }

        User user = users.findById(userId).orElseThrow(ApiProblem::invalidCredentials);
        if (name != null) {
            user.changeDisplayName(name.value(), clock.instant());
        }
        if (text != null) {
            user.changeBio(text.value(), clock.instant());
        }
        return user;
    }

    /** A field present in the request; {@code value} may be null or empty to clear it. */
    public record Change(String value) {
    }
}
