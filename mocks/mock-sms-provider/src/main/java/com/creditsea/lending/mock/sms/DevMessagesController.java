package com.creditsea.lending.mock.sms;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Development-only lookup of the last SMS sent to a number, so Postman and automated tests can
 * read the OTP. The bean exists only in the {@code dev} profile: in any other profile the path
 * simply does not exist (404).
 */
@RestController
@Profile("dev")
public class DevMessagesController {

    private static final Pattern OTP = Pattern.compile("\\b(\\d{4,8})\\b");
    private final MessageStore store;

    public DevMessagesController(MessageStore store) {
        this.store = store;
    }

    @GetMapping("/dev/messages/latest")
    public ResponseEntity<Map<String, Object>> latest(@RequestParam String mobile) {
        return store.latest(mobile)
                .map(message -> {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("messageId", message.messageId());
                    body.put("to", message.to());
                    body.put("text", message.text());
                    Matcher matcher = OTP.matcher(message.text());
                    body.put("otp", matcher.find() ? matcher.group(1) : null);
                    body.put("reference", message.reference());
                    body.put("sentAt", message.sentAt());
                    return ResponseEntity.ok(body);
                })
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("error", "NO_MESSAGES")));
    }
}
