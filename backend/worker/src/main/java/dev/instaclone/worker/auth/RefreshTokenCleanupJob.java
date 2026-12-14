package dev.instaclone.worker.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes refresh tokens that expired or were revoked more than 7 days ago. The grace period keeps
 * recently revoked families around for investigating reuse alerts. Batches keep each delete short.
 */
@Component
public class RefreshTokenCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleanupJob.class);
    static final int BATCH_SIZE = 1_000;

    private final JdbcClient jdbc;

    public RefreshTokenCleanupJob(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "${app.jobs.refresh-token-cleanup.cron:0 30 3 * * *}", zone = "UTC")
    public void run() {
        int deleted = purge();
        log.info("refresh token cleanup deleted={}", deleted);
    }

    /** Returns the number of rows deleted. */
    public int purge() {
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.sql("""
                    DELETE FROM refresh_tokens
                    WHERE id IN (
                        SELECT id FROM refresh_tokens
                        WHERE expires_at < now() - interval '7 days'
                           OR revoked_at < now() - interval '7 days'
                        LIMIT :batch)
                    """)
                    .param("batch", BATCH_SIZE)
                    .update();
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
