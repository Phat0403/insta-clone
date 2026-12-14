package dev.instaclone.api.profile;

import dev.instaclone.api.media.MediaProperties;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Loads {@link UserSummary}s for any number of users in one query (no N+1 on lists). */
@Component
public class UserSummaryLoader {

    private final JdbcClient jdbc;
    private final MediaProperties media;

    public UserSummaryLoader(JdbcClient jdbc, MediaProperties media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    public Map<Long, UserSummary> load(Collection<Long> userIds) {
        Map<Long, UserSummary> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                SELECT u.id, u.username, u.display_name, m.object_key AS avatar_key
                FROM users u LEFT JOIN media m ON m.id = u.avatar_media_id
                WHERE u.id IN (:ids)""")
                .param("ids", userIds)
                .query((rs, i) -> {
                    long id = rs.getLong("id");
                    result.put(id, new UserSummary(Long.toString(id), rs.getString("username"),
                            rs.getString("display_name"), media.publicUrlOrNull(rs.getString("avatar_key"))));
                    return id;
                })
                .list();
        return result;
    }
}
