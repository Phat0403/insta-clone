package dev.instaclone.worker.jobs;

import dev.instaclone.common.jobs.TraceContexts;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JobsProperties.class)
public class JobsConfiguration {

    /** Every {@link JobHandler} bean, by type. Turn claiming off with {@code app.jobs.enabled=false}. */
    @Bean
    @ConditionalOnBooleanProperty("app.jobs.enabled")
    JobRunner jobRunner(JobStore store, List<JobHandler<?>> handlers, JobsProperties properties,
            TransactionTemplate transactions, TraceContexts traces, Tracer tracer, MeterRegistry meters) {
        return new JobRunner("jobs", store, handlers, properties, transactions, traces, tracer, meters);
    }
}
