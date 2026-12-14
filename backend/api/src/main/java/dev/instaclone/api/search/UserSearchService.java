package dev.instaclone.api.search;

import dev.instaclone.api.media.MediaProperties;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.account.UserSearchRules;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Username prefix search for the type-ahead. A range scan on the unique {@code COLLATE "C"}
 * username index: {@code [q, q || '~')} holds exactly the usernames starting with {@code q},
 * because every username character sorts below {@code ~}. Ranked exact match first, then by
 * followers, then alphabetically. See docs/benchmarks/user-search.md.
 */
@Service
public class UserSearchService {

    static final String SEARCH_SQL = """
            SELECT id, username, display_name, avatar_media_id, follower_count
            FROM users
            WHERE username >= :q AND username < :q || '~'
            ORDER BY (username = :q) DESC, follower_count DESC, username ASC
            LIMIT :limit""";

    private final JdbcClient jdbc;
    private final MediaProperties media;

    public UserSearchService(JdbcClient jdbc, MediaProperties media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    @Transactional(readOnly = true)
    public List<UserSearchResult> search(String rawQuery, Integer rawLimit) {
        String query = UserSearchRules.normalize(rawQuery);
        List<FieldError> errors = new ArrayList<>(2);
        UserSearchRules.checkLength(query).ifPresent(errors::add);
        UserSearchRules.checkLimit(rawLimit).ifPresent(errors::add);
        if (!errors.isEmpty()) {
            throw ApiProblem.validation(errors);
        }
        if (!UserSearchRules.canMatch(query)) {
            return List.of();
        }
        return jdbc.sql(SEARCH_SQL)
                .param("q", query)
                .param("limit", UserSearchRules.limitOrDefault(rawLimit))
                .query((rs, i) -> {
                    Long avatar = (Long) rs.getObject("avatar_media_id");
                    return new UserSearchResult(Long.toString(rs.getLong("id")), rs.getString("username"),
                            rs.getString("display_name"), avatar == null ? null : media.publicUrl(avatar),
                            rs.getLong("follower_count"));
                })
                .list();
    }
}
