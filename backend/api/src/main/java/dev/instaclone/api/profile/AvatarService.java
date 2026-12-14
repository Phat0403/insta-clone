package dev.instaclone.api.profile;

import dev.instaclone.api.media.MediaService;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Attaches the new avatar and releases the old one in one transaction, with the user row locked. */
@Service
public class AvatarService {

    private final JdbcClient jdbc;
    private final MediaService media;

    public AvatarService(JdbcClient jdbc, MediaService media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    @Transactional
    public void set(long userId, long mediaId) {
        Long current = currentAvatarForUpdate(userId);
        if (current != null && current == mediaId) {
            return;
        }
        media.attachAvatar(userId, mediaId);
        if (current != null) {
            media.detach(current);
        }
        jdbc.sql("UPDATE users SET avatar_media_id = :media WHERE id = :id")
                .param("media", mediaId)
                .param("id", userId)
                .update();
    }

    @Transactional
    public void remove(long userId) {
        Long current = currentAvatarForUpdate(userId);
        if (current != null) {
            media.detach(current);
            jdbc.sql("UPDATE users SET avatar_media_id = NULL WHERE id = :id").param("id", userId).update();
        }
    }

    /** The current avatar id or null; locks the user row so concurrent avatar changes serialize. */
    private Long currentAvatarForUpdate(long userId) {
        return jdbc.sql("SELECT avatar_media_id FROM users WHERE id = :id FOR UPDATE")
                .param("id", userId)
                .query((rs, i) -> Optional.ofNullable((Long) rs.getObject("avatar_media_id")))
                .single()
                .orElse(null);
    }
}
