package dev.instaclone.api.demo;

import dev.instaclone.common.jobs.JobQueue;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Local check of the job queue end to end (profile {@code demo-jobs}, never active in a deployed
 * configuration): enqueues a {@code demo.echo} job, which the worker logs in the same trace.
 */
@RestController
@Profile("demo-jobs")
public class DemoJobsController {

    record Echo(String message) {
    }

    private final JobQueue jobs;

    public DemoJobsController(JobQueue jobs) {
        this.jobs = jobs;
    }

    @PostMapping("/api/v1/demo/jobs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public Map<String, String> enqueue(@RequestParam(defaultValue = "hello") String message) {
        return Map.of("jobId", Long.toString(jobs.enqueue("demo.echo", new Echo(message))));
    }
}
