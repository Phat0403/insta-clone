package dev.instaclone.worker.jobs;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.stereotype.Component;

/**
 * Operator actions on the worker's management port (internal only, never routed publicly; reach
 * it through an SSH tunnel, see docs/runbooks/job-queue.md):
 * {@code GET /actuator/jobs[?type=]} lists dead jobs, {@code POST /actuator/jobs} with
 * {@code {"id": "..."}} or {@code {"type": "..."}} requeues them.
 */
@Component
@Endpoint(id = "jobs")
public class JobsEndpoint {

    private final JobStore store;

    public JobsEndpoint(JobStore store) {
        this.store = store;
    }

    @ReadOperation
    public Map<String, List<JobStore.DeadJob>> dead(@Nullable String type) {
        return Map.of("dead", store.dead(type, 100));
    }

    @WriteOperation
    public Map<String, Integer> requeue(@Nullable String id, @Nullable String type) {
        if (id == null && type == null) {
            throw new IllegalArgumentException("Give the id of a dead job or a type to requeue all dead jobs of it");
        }
        return Map.of("requeued", store.requeueDead(id == null ? null : Long.valueOf(id), type));
    }
}
