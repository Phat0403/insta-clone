package dev.instaclone.common.telemetry;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.time.Instant;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.JsonWriterStructuredLogFormatter;
import org.springframework.core.env.Environment;

/**
 * One-line JSON log events, selected with {@code LOG_FORMAT=json} (always on in the {@code cloud}
 * profile): {@code timestamp}, {@code level}, {@code logger}, {@code thread}, {@code message},
 * {@code service.name}, {@code service.version}, and {@code trace_id}/{@code span_id} when the
 * event is logged inside a span; a throwable adds {@code error.type}, {@code error.message} and
 * {@code error.stack_trace}. The collector parses these names (docs/observability.md). No MDC or
 * key-value pairs beyond these, so nothing is logged by accident.
 */
public class JsonLogFormatter extends JsonWriterStructuredLogFormatter<ILoggingEvent> {

    public JsonLogFormatter(Environment environment) {
        super(members -> members(environment, members), null);
    }

    private static void members(Environment environment, JsonWriter.Members<ILoggingEvent> members) {
        String service = environment.getProperty("spring.application.name", "unknown_service");
        String version = environment.getProperty("app.telemetry.service-version", "dev");
        members.add("timestamp", ILoggingEvent::getInstant).as(Instant::toString);
        members.add("level", ILoggingEvent::getLevel).as(Level::toString);
        members.add("logger", ILoggingEvent::getLoggerName);
        members.add("thread", ILoggingEvent::getThreadName);
        members.add("message", ILoggingEvent::getFormattedMessage);
        members.add("service.name", service);
        members.add("service.version", version);
        // Micrometer Tracing keeps the current span's ids in the MDC.
        members.add("trace_id", event -> event.getMDCPropertyMap().get("traceId")).whenHasLength();
        members.add("span_id", event -> event.getMDCPropertyMap().get("spanId")).whenHasLength();
        members.add("error.type", ILoggingEvent::getThrowableProxy).whenNotNull().as(IThrowableProxy::getClassName);
        members.add("error.message", ILoggingEvent::getThrowableProxy).whenNotNull().as(IThrowableProxy::getMessage)
                .whenNotNull();
        members.add("error.stack_trace", ILoggingEvent::getThrowableProxy).whenNotNull().as(ThrowableProxyUtil::asString);
    }
}
