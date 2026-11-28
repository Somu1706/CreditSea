package com.creditsea.lending.commons.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import com.creditsea.lending.commons.masking.Masking;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;

import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/**
 * One-line JSON log format used by every service, with PII masking applied to the message, MDC
 * values and stack traces.
 *
 * <p>Code must never log PII in the first place. This formatter is the safety net for the cases
 * where it slips through (an exception message that echoes input, a library logging a URL).
 *
 * <p>Enabled with {@code logging.structured.format.console=com.creditsea.lending.commons.logging.MaskingJsonLogFormatter}.
 */
public class MaskingJsonLogFormatter implements StructuredLogFormatter<ILoggingEvent> {

    private static final int MAX_STACK_TRACE_CHARS = 8_000;

    private final JsonWriter<ILoggingEvent> writer;

    public MaskingJsonLogFormatter(Environment environment) {
        String service = environment.getProperty("spring.application.name", "unknown");
        this.writer = JsonWriter.<ILoggingEvent>of(members -> {
            members.add("@timestamp", event -> Instant.ofEpochMilli(event.getTimeStamp()).toString());
            members.add("level", event -> event.getLevel().toString());
            members.add("service", service);
            members.add("logger", ILoggingEvent::getLoggerName);
            members.add("thread", ILoggingEvent::getThreadName);
            members.add("message", event -> Masking.maskFreeText(event.getFormattedMessage()));
            members.add("context", MaskingJsonLogFormatter::maskedMdc).whenNot(Map::isEmpty);
            members.add("error", MaskingJsonLogFormatter::error).whenNotNull();
        }).withNewLineAtEnd();
    }

    @Override
    public String format(ILoggingEvent event) {
        return writer.writeToString(event);
    }

    private static Map<String, String> maskedMdc(ILoggingEvent event) {
        Map<String, String> masked = new TreeMap<>();
        Map<String, String> mdc = event.getMDCPropertyMap();
        if (mdc != null) {
            mdc.forEach((key, value) -> masked.put(key, Masking.maskFreeText(value)));
        }
        return masked;
    }

    private static Map<String, String> error(ILoggingEvent event) {
        IThrowableProxy proxy = event.getThrowableProxy();
        if (proxy == null) {
            return null;
        }
        String stackTrace = Masking.maskFreeText(ThrowableProxyUtil.asString(proxy));
        if (stackTrace.length() > MAX_STACK_TRACE_CHARS) {
            stackTrace = stackTrace.substring(0, MAX_STACK_TRACE_CHARS) + "...(truncated)";
        }
        Map<String, String> error = new TreeMap<>();
        error.put("type", proxy.getClassName());
        error.put("message", Masking.maskFreeText(proxy.getMessage()));
        error.put("stackTrace", stackTrace);
        return error;
    }
}
