package dev.instaclone.worker.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.SharedPostgres;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.jdbc.core.JdbcTemplate;

/** Applies the api module's migrations so the worker test sees the real schema. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.enabled=true",
        "spring.flyway.locations=filesystem:../api/src/main/resources/db/migration"})
@ImportTestcontainers(SharedPostgres.class)
class RefreshTokenCleanupJobIT {

    @Autowired
    RefreshTokenCleanupJob job;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        jdbc.update("delete from refresh_tokens");
        jdbc.update("delete from users");
        jdbc.update("""
                insert into users (id, username, email, password_hash, created_at, updated_at)
                values (1, 'cleanup_user', 'cleanup@example.com', 'x', now(), now())""");
        insert(10, "now() + interval '30 days'", "null");            // live
        insert(11, "now() - interval '8 days'", "null");             // expired long ago
        insert(12, "now() - interval '2 days'", "null");             // recently expired: kept for investigations
        insert(13, "now() + interval '20 days'", "now() - interval '9 days'"); // revoked long ago
        insert(14, "now() + interval '20 days'", "now() - interval '1 day'");  // recently revoked
    }

    @Test
    void deletesOnlyTokensExpiredOrRevokedMoreThanSevenDaysAgo() {
        int deleted = job.purge();

        assertThat(deleted).isEqualTo(2);
        List<Long> remaining = jdbc.queryForList("select id from refresh_tokens order by id", Long.class);
        assertThat(remaining).containsExactly(10L, 12L, 14L);
    }

    @Test
    void deletingAUserRemovesMediaThatIsStillInAPost() {
        jdbc.update("""
                insert into media (id, owner_id, status, content_type, declared_size, object_key, created_at)
                values (50, 1, 'UPLOADED', 'image/jpeg', 10, 'originals/cleanup-user.jpg', now())""");
        jdbc.update("insert into posts (id, author_id, caption, created_at) values (60, 1, '', now())");
        jdbc.update("insert into post_media (post_id, media_id, position) values (60, 50, 0)");

        jdbc.update("delete from users");

        assertThat(jdbc.queryForObject("select count(*) from post_media", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from media", Integer.class)).isZero();
    }

    @Test
    void deletesInBatchesUntilNothingIsLeft() {
        jdbc.update("""
                insert into refresh_tokens (id, user_id, family_id, token_hash, created_at, expires_at)
                select 1000 + g, 1, 1, decode(md5('batch-' || g), 'hex'), now() - interval '40 days', now() - interval '10 days'
                from generate_series(1, ?) g""", RefreshTokenCleanupJob.BATCH_SIZE + 500);

        assertThat(job.purge()).isEqualTo(RefreshTokenCleanupJob.BATCH_SIZE + 500 + 2);
    }

    private void insert(long id, String expiresAt, String revokedAt) {
        jdbc.update("insert into refresh_tokens (id, user_id, family_id, token_hash, created_at, expires_at, revoked_at) "
                + "values (?, 1, ?, decode(md5(?::text), 'hex'), now() - interval '40 days', " + expiresAt + ", "
                + revokedAt + ")", id, id, id);
    }
}
