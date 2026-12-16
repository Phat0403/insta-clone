package dev.instaclone.common.telemetry;

import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.exporter.SpanExportingPredicate;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanId;
import net.ttddyy.observation.tracing.DataSourceBaseContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Telemetry shared by api and worker (docs/observability.md). Export, sampling, propagation and
 * resource attributes are properties in each application's {@code application.yaml}; this keeps
 * the traces about what serves users and does work, not the noise around it.
 */
@Configuration(proxyBeanMethods = false)
public class TelemetryConfiguration {

    /**
     * Requests to the internal actuator endpoints (container health checks every few seconds)
     * produce no span and no {@code http.server.requests} series, and database calls are recorded
     * only inside a trace (a request, a job), so background polling does not start a trace per
     * query.
     */
    @Bean
    ObservationPredicate telemetryNoiseFilter() {
        return (name, context) -> {
            if (context instanceof ServerRequestObservationContext server) {
                return !server.getCarrier().getRequestURI().startsWith("/actuator");
            }
            if (context instanceof DataSourceBaseContext) {
                // Jobs put their span in scope without an observation: look at the span too.
                return context.getParentObservation() != null || Span.current().getSpanContext().isValid();
            }
            return true;
        };
    }

    /**
     * Valkey commands outside a trace are not exported. Lettuce creates its observations on its
     * event loop and sets the parent afterwards, so this cannot be decided when they are created.
     */
    @Bean
    SpanExportingPredicate valkeyCommandsOnlyInsideATrace() {
        return span -> !"redis".equals(span.getTags().get("db.system"))
                || (span.getParentId() != null && SpanId.isValid(span.getParentId()));
    }
}
