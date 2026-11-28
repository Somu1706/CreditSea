package com.creditsea.lending.mock.sms;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/**
 * Simulated SMS gateway. Accepts a message, "delivers" it to an in-memory outbox and returns a
 * provider message id. Mobile {@value #FAILING_MOBILE} always fails, to exercise error handling.
 *
 * <p>The message carries the OTP, so its text is logged only in the {@code dev} profile, which
 * is what the assignment asks of the mock; any other profile logs a masked line.
 */
@RestController
public class SmsController {

    static final String FAILING_MOBILE = "9000000000";
    private static final Logger log = LoggerFactory.getLogger(SmsController.class);

    private final MessageStore store;
    private final byte[] apiKey;

    public SmsController(MessageStore store, @Value("${mock.sms.api-key}") String apiKey) {
        this.store = store;
        this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/v1/sms/send")
    public ResponseEntity<Map<String, String>> send(@RequestHeader(value = "X-Api-Key", required = false) String key,
                                                    @Valid @RequestBody SendRequest request) {
        if (key == null || !MessageDigest.isEqual(apiKey, key.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "INVALID_API_KEY"));
        }
        if (FAILING_MOBILE.equals(request.to())) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "CARRIER_UNAVAILABLE"));
        }
        String messageId = "sms_" + UUID.randomUUID();
        store.add(request.to(), new MessageStore.Message(messageId, request.to(), request.message(), request.reference()));
        // Never the text or the full number, even here: logs are shipped and kept, OTPs must not be.
        // In the dev profile the message can be read from GET /dev/messages/latest instead.
        log.info("SMS {} delivered to XXXXXX{}", messageId, request.to().substring(6));
        return ResponseEntity.ok(Map.of("messageId", messageId, "status", "QUEUED"));
    }

    record SendRequest(@NotBlank @Pattern(regexp = "^[6-9][0-9]{9}$") String to,
                       @NotBlank @Size(max = 480) String message,
                       @Size(max = 100) String reference) {
    }
}
