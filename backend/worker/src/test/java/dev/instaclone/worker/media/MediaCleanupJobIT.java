package dev.instaclone.worker.media;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.common.test.SharedPostgres;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.enabled=true",
        "spring.flyway.locations=filesystem:../api/src/main/resources/db/migration"})
@ImportTestcontainers(SharedPostgres.class)
class MediaCleanupJobIT {

    private static final S3Client S3 = SharedMinio.client();

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        SharedMinio.register(registry);
    }

    @AfterAll
    static void closeClient() {
        S3.close();
    }

    @Autowired
    MediaCleanupJob job;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MeterRegistry meters;

    @BeforeEach
    void reset() {
        objectKeys().forEach(key -> S3.deleteObject(request -> request.bucket(SharedMinio.BUCKET).key(key)));
        jdbc.update("update users set avatar_media_id = null");
        jdbc.update("delete from posts");
        jdbc.update("delete from media");
        jdbc.update("delete from refresh_tokens");
        jdbc.update("delete from users");
        jdbc.update("""
                insert into users (id, username, email, password_hash, created_at, updated_at)
                values (1, 'media_owner', 'media@example.com', 'x', now(), now())""");
    }

    @Test
    void deletesOnlyMediaUnattachedForMoreThanADay() {
        media(101, "PENDING", "now() - interval '25 hours'", null, null);              // abandoned upload
        media(102, "UPLOADED", "now() - interval '25 hours'", null, null);             // never attached
        media(103, "UPLOADED", "now() - interval '3 days'", null, "now() - interval '26 hours'"); // released avatar
        media(104, "UPLOADED", "now() - interval '2 hours'", null, null);              // recent
        media(105, "UPLOADED", "now() - interval '3 days'", "now() - interval '3 days'", null); // attached
        media(106, "UPLOADED", "now() - interval '3 days'", null, "now() - interval '1 hour'");  // released recently
        double before = meters.counter("media.cleanup.deleted").count();

        int deleted = job.purge();

        assertThat(deleted).isEqualTo(3);
        assertThat(jdbc.queryForList("select id from media order by id", Long.class)).containsExactly(104L, 105L, 106L);
        assertThat(objectKeys()).containsExactlyInAnyOrder("originals/104", "originals/105", "originals/106");
        assertThat(meters.counter("media.cleanup.deleted").count() - before).isEqualTo(3);
    }

    @Test
    void removesTheMediaOfADeletedPostAfterTheGracePeriod() {
        jdbc.update("insert into posts (id, author_id, caption, created_at) values (10, 1, 'deleted', now() - interval '3 days')");
        jdbc.update("insert into posts (id, author_id, caption, created_at) values (11, 1, 'kept', now() - interval '3 days')");
        media(301, "UPLOADED", "now() - interval '3 days'", "now() - interval '3 days'", null);
        media(302, "UPLOADED", "now() - interval '3 days'", "now() - interval '3 days'", null);
        media(303, "UPLOADED", "now() - interval '3 days'", "now() - interval '3 days'", null);
        jdbc.update("insert into post_media (post_id, media_id, position) values (10, 301, 0), (10, 302, 1), (11, 303, 0)");
        // What deleting post 10 does (PostService.delete), 25 hours ago.
        jdbc.update("""
                update media set attached_at = null, detached_at = now() - interval '25 hours'
                where id in (select media_id from post_media where post_id = 10)""");
        jdbc.update("delete from posts where id = 10");

        assertThat(job.purge()).isEqualTo(2);
        assertThat(jdbc.queryForList("select id from media order by id", Long.class)).containsExactly(303L);
        assertThat(objectKeys()).containsExactly("originals/303");
    }

    @Test
    void keepsSharedPoolObjectsWhenTheirRowsGo() {
        S3.putObject(request -> request.bucket(SharedMinio.BUCKET).key("originals/pool/abc.jpg"), RequestBody.fromString("img"));
        for (long id : List.of(401L, 402L)) {
            jdbc.update("insert into media (id, owner_id, status, content_type, declared_size, object_key, created_at) "
                    + "values (?, 1, 'UPLOADED', 'image/jpeg', 3, 'originals/pool/abc.jpg', now() - interval '2 days')", id);
        }

        assertThat(job.purge()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from media", Integer.class)).isZero();
        assertThat(objectKeys()).containsExactly("originals/pool/abc.jpg");
    }

    @Test
    void worksThroughMoreThanOneBatch() {
        for (int i = 0; i < MediaCleanupJob.BATCH_SIZE + 20; i++) {
            media(1_000 + i, "PENDING", "now() - interval '2 days'", null, null);
        }

        assertThat(job.purge()).isEqualTo(MediaCleanupJob.BATCH_SIZE + 20);
        assertThat(objectKeys()).isEmpty();
    }

    @Test
    void anAlreadyMissingObjectIsNotAnError() {
        jdbc.update("""
                insert into media (id, owner_id, status, content_type, declared_size, object_key, created_at)
                values (200, 1, 'PENDING', 'image/jpeg', 10, 'originals/200', now() - interval '2 days')""");

        assertThat(job.purge()).isEqualTo(1);
    }

    private void media(long id, String status, String createdAt, String attachedAt, String detachedAt) {
        jdbc.update("insert into media (id, owner_id, status, content_type, declared_size, object_key, created_at, "
                + "attached_at, detached_at) values (?, 1, ?, 'image/jpeg', 3, ?, " + createdAt + ", " + attachedAt
                + ", " + detachedAt + ")", id, status, "originals/" + id);
        S3.putObject(request -> request.bucket(SharedMinio.BUCKET).key("originals/" + id), RequestBody.fromString("img"));
    }

    private static List<String> objectKeys() {
        return S3.listObjectsV2Paginator(request -> request.bucket(SharedMinio.BUCKET).prefix("originals/"))
                .contents().stream().map(o -> o.key()).toList();
    }
}
