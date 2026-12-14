package dev.instaclone.api.post;

import dev.instaclone.common.account.FieldError;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Shape rules for a new post, checked before anything touches the database. */
public final class PostRules {

    public static final int MAX_MEDIA = 10;
    public static final int MAX_CAPTION = 2_200;

    private PostRules() {
    }

    /** Field errors for the request; {@code mediaIds} must already be parsed (null entries are invalid ids). */
    public static List<FieldError> check(List<Long> mediaIds, String caption) {
        List<FieldError> errors = new ArrayList<>(2);
        if (mediaIds == null || mediaIds.isEmpty() || mediaIds.size() > MAX_MEDIA) {
            errors.add(new FieldError("mediaIds", "A post needs 1 to %d photos".formatted(MAX_MEDIA)));
        } else if (mediaIds.stream().anyMatch(Objects::isNull)) {
            errors.add(new FieldError("mediaIds", "Media ids must not be null"));
        } else if (new HashSet<>(mediaIds).size() != mediaIds.size()) {
            errors.add(new FieldError("mediaIds", "Each photo can appear only once"));
        }
        if (caption != null && caption.codePointCount(0, caption.length()) > MAX_CAPTION) {
            errors.add(new FieldError("caption", "Caption must be at most %d characters".formatted(MAX_CAPTION)));
        }
        return errors;
    }
}
