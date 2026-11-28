package com.creditsea.lending.commons.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MaskingJsonLogFormatterTest {

    private final MaskingJsonLogFormatter formatter =
            new MaskingJsonLogFormatter(new MockEnvironment().withProperty("spring.application.name", "customer-service"));
    private final Logger logger = new LoggerContext().getLogger("test");

    @Test
    void writesOneJsonLineWithServiceAndRequestId() {
        LoggingEvent event = new LoggingEvent("fqcn", logger, Level.INFO, "Customer registered", null, null);
        event.setMDCPropertyMap(Map.of("requestId", "req-12345678"));

        String line = formatter.format(event);
        JsonNode json = JsonMapper.builder().build().readTree(line);

        assertThat(line).endsWith("\n").doesNotContain("\n{");
        assertThat(json.get("service").asString()).isEqualTo("customer-service");
        assertThat(json.get("level").asString()).isEqualTo("INFO");
        assertThat(json.get("context").get("requestId").asString()).isEqualTo("req-12345678");
        assertThat(json.has("error")).isFalse();
    }

    @Test
    void masksPiiInMessageMdcAndStackTrace() {
        Exception failure = new IllegalStateException("duplicate PAN ABCPV1234K for mobile 9876543210");
        LoggingEvent event = new LoggingEvent("fqcn", logger, Level.ERROR,
                "Registration failed for {} with Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig",
                failure, new Object[]{"ABCPV1234K"});
        event.setMDCPropertyMap(Map.of("mobile", "9876543210"));

        String line = formatter.format(event);

        assertThat(line).doesNotContain("ABCPV1234K", "9876543210", "eyJhbGciOiJIUzI1NiJ9")
                .contains("XXXXX1234X", "XXXXXX3210", "IllegalStateException");
    }
}
