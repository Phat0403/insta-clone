package dev.instaclone.worker.jobs;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Every SQL statement of the queue. Times always come from the database's {@code now()}. */
@Component
public class JobStore {

    static final int MAX_ERROR_CHARS = 4_000;

    /** A job this worker now holds, until {@code lease_until} or completion. */
    public record ClaimedJob(long id, String type, String payload, int attempts, int maxAttempts, UUID leaseToken,
            String traceparent, String tracestate) {
    }

    public record DeadJob(String id, String type, int attempts, String lastError, Instant finishedAt) {
    }

    public record TypeStats(String type, long backlog, double oldestAgeSeconds, long dead) {
    }

    private final JdbcClient jdbc;

    public JobStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claims up to {@code limit} ready jobs in one short statement: SKIP LOCKED lets concurrent
     * workers take different rows without waiting, and nothing stays locked while handlers run.
     * The attempt is counted here, so an execution that crashes still counts.
     */
    public List<ClaimedJob> claim(int limit) {
        UUID token = UUID.randomUUID();
        return jdbc.sql("""
                UPDATE jobs SET state = 'RUNNING', attempts = attempts + 1, lease_token = :token,
                       lease_until = now() + make_interval(secs => lease_seconds), updated_at = now()
                WHERE id IN (SELECT id FROM jobs WHERE state = 'PENDING' AND run_at <= now()
                             ORDER BY run_at LIMIT :limit FOR UPDATE SKIP LOCKED)
                RETURNING id, type, payload::text AS payload, attempts, max_attempts, traceparent, tracestate""")
                .param("token", token)
                .param("limit", limit)
                .query((rs, i) -> new ClaimedJob(rs.getLong("id"), rs.getString("type"), rs.getString("payload"),
                        rs.getInt("attempts"), rs.getInt("max_attempts"), token, rs.getString("traceparent"),
                        rs.getString("tracestate")))
                .list();
    }

    /** False when the lease was lost (expired and re-claimed): the completion is rejected. */
    public boolean succeed(ClaimedJob job) {
        return jdbc.sql("""
                UPDATE jobs SET state = 'SUCCEEDED', finished_at = now(), updated_at = now(),
                       lease_token = NULL, lease_until = NULL
                WHERE id = :id AND lease_token = :token AND state = 'RUNNING'""")
                .param("id", job.id())
                .param("token", job.leaseToken())
                .update() == 1;
    }

    public boolean retry(ClaimedJob job, Duration delay, String error) {
        return jdbc.sql("""
                UPDATE jobs SET state = 'PENDING', run_at = now() + make_interval(secs => :delay),
                       last_error = :error, updated_at = now(), lease_token = NULL, lease_until = NULL
                WHERE id = :id AND lease_token = :token AND state = 'RUNNING'""")
                .param("delay", delay.toMillis() / 1000.0)
                .param("error", truncate(error))
                .param("id", job.id())
                .param("token", job.leaseToken())
                .update() == 1;
    }

    public boolean dead(ClaimedJob job, String error) {
        return jdbc.sql("""
                UPDATE jobs SET state = 'DEAD', last_error = :error, finished_at = now(), updated_at = now(),
                       lease_token = NULL, lease_until = NULL
                WHERE id = :id AND lease_token = :token AND state = 'RUNNING'""")
                .param("error", truncate(error))
                .param("id", job.id())
                .param("token", job.leaseToken())
                .update() == 1;
    }

    /**
     * Running jobs whose lease ran out (their worker died or is too slow) become pending again
     * after the base delay, or dead when out of attempts. Returns how many were released.
     */
    public int releaseExpiredLeases(Duration retryBase) {
        return jdbc.sql("""
                UPDATE jobs SET
                       state = CASE WHEN attempts >= max_attempts THEN 'DEAD' ELSE 'PENDING' END,
                       finished_at = CASE WHEN attempts >= max_attempts THEN now() END,
                       run_at = now() + make_interval(secs => :delay),
                       last_error = 'lease expired after attempt ' || attempts,
                       lease_token = NULL, lease_until = NULL, updated_at = now()
                WHERE state = 'RUNNING' AND lease_until < now()""")
                .param("delay", retryBase.toMillis() / 1000.0)
                .update();
    }

    /** Per type: ready pending jobs, age of the oldest of them, and dead jobs. One aggregate query. */
    public List<TypeStats> stats() {
        return jdbc.sql("""
                SELECT type,
                       count(*) FILTER (WHERE state = 'PENDING' AND run_at <= now()) AS backlog,
                       coalesce(extract(epoch FROM now() - min(run_at) FILTER (WHERE state = 'PENDING' AND run_at <= now())), 0) AS oldest,
                       count(*) FILTER (WHERE state = 'DEAD') AS dead
                FROM jobs WHERE state IN ('PENDING', 'DEAD')
                GROUP BY type""")
                .query((rs, i) -> new TypeStats(rs.getString("type"), rs.getLong("backlog"), rs.getDouble("oldest"),
                        rs.getLong("dead")))
                .list();
    }

    public List<DeadJob> dead(String type, int limit) {
        return jdbc.sql("""
                SELECT id, type, attempts, last_error, finished_at FROM jobs
                WHERE state = 'DEAD' AND (CAST(:type AS varchar) IS NULL OR type = :type)
                ORDER BY finished_at DESC LIMIT :limit""")
                .param("type", type)
                .param("limit", limit)
                .query((rs, i) -> new DeadJob(Long.toString(rs.getLong("id")), rs.getString("type"),
                        rs.getInt("attempts"), rs.getString("last_error"), rs.getTimestamp("finished_at").toInstant()))
                .list();
    }

    /** Dead jobs back to pending with attempts reset; by id, or all of a type. Returns how many. */
    public int requeueDead(Long id, String type) {
        return jdbc.sql("""
                UPDATE jobs SET state = 'PENDING', attempts = 0, run_at = now(), finished_at = NULL, updated_at = now()
                WHERE state = 'DEAD' AND (CAST(:id AS bigint) IS NULL OR id = :id)
                  AND (CAST(:type AS varchar) IS NULL OR type = :type)""")
                .param("id", id)
                .param("type", type)
                .update();
    }

    /** Deletes up to {@code batch} succeeded jobs finished before {@code olderThan} ago. */
    public int deleteSucceeded(Duration olderThan, int batch) {
        return jdbc.sql("""
                DELETE FROM jobs WHERE id IN (
                    SELECT id FROM jobs WHERE state = 'SUCCEEDED' AND finished_at < now() - make_interval(secs => :age)
                    LIMIT :batch)""")
                .param("age", olderThan.toSeconds())
                .param("batch", batch)
                .update();
    }

    static String truncate(String error) {
        return error == null || error.length() <= MAX_ERROR_CHARS ? error : error.substring(0, MAX_ERROR_CHARS);
    }
}
