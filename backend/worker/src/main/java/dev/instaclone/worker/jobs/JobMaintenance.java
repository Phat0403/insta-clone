package dev.instaclone.worker.jobs;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodic queue upkeep: releases expired leases (every 15 s), refreshes the per-type gauges
 * (every 15 s) and deletes old succeeded jobs (daily). Safe to run on several workers at once.
 */
@Component
public class JobMaintenance {

    static final int RETENTION_BATCH = 10_000;
    private static final Logger log = LoggerFactory.getLogger(JobMaintenance.class);

    private final JobStore store;
    private final JobsProperties properties;
    private final MultiGauge backlog;
    private final MultiGauge oldestAge;
    private final MultiGauge dead;

    public JobMaintenance(JobStore store, JobsProperties properties, MeterRegistry meters) {
        this.store = store;
        this.properties = properties;
        this.backlog = MultiGauge.builder("jobs.backlog").description("Pending jobs that are ready to run")
                .register(meters);
        this.oldestAge = MultiGauge.builder("jobs.oldest.age").baseUnit("seconds")
                .description("How long the oldest ready job has been waiting (queue lag)").register(meters);
        this.dead = MultiGauge.builder("jobs.dead").description("Dead jobs waiting for an operator").register(meters);
    }

    @Scheduled(fixedDelayString = "${app.jobs.sweep-interval:15s}", initialDelayString = "${app.jobs.sweep-interval:15s}")
    public void releaseExpiredLeases() {
        int released = store.releaseExpiredLeases(properties.retryBase());
        if (released > 0) {
            log.warn("Released {} jobs whose lease expired", released);
        }
    }

    @Scheduled(fixedDelayString = "${app.jobs.metrics-interval:15s}")
    public void refreshGauges() {
        List<JobStore.TypeStats> stats = store.stats();
        backlog.register(stats.stream().map(s -> MultiGauge.Row.of(Tags.of("type", s.type()), s.backlog())).toList(), true);
        oldestAge.register(stats.stream().map(s -> MultiGauge.Row.of(Tags.of("type", s.type()), s.oldestAgeSeconds()))
                .toList(), true);
        dead.register(stats.stream().map(s -> MultiGauge.Row.of(Tags.of("type", s.type()), s.dead())).toList(), true);
    }

    @Scheduled(cron = "${app.jobs.retention-cron:0 30 3 * * *}")
    public int deleteOldSucceeded() {
        int total = 0;
        int deleted;
        do {
            deleted = store.deleteSucceeded(properties.retention(), RETENTION_BATCH);
            total += deleted;
        } while (deleted == RETENTION_BATCH);
        if (total > 0) {
            log.info("Deleted {} succeeded jobs older than {}", total, properties.retention());
        }
        return total;
    }
}
