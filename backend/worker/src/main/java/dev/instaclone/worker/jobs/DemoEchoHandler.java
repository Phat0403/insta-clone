package dev.instaclone.worker.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Logs {@code demo.echo} jobs (profile {@code demo-jobs} only): the log line carries the request's trace id. */
@Component
@Profile("demo-jobs")
public class DemoEchoHandler implements JobHandler<DemoEchoHandler.Echo> {

    private static final Logger log = LoggerFactory.getLogger(DemoEchoHandler.class);

    public record Echo(String message) {
    }

    @Override
    public String type() {
        return "demo.echo";
    }

    @Override
    public Class<Echo> payloadType() {
        return Echo.class;
    }

    @Override
    public void handle(JobContext context, Echo payload) {
        log.info("demo.echo job {} (attempt {}): {}", context.jobId(), context.attempt(), payload.message());
    }
}
