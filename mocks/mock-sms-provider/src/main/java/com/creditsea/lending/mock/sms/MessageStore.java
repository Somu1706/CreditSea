package com.creditsea.lending.mock.sms;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Last few messages per mobile number, in memory. A mock: nothing is persisted. */
@Component
public class MessageStore {

    private static final int KEEP_PER_MOBILE = 10;
    private final Map<String, Deque<Message>> byMobile = new ConcurrentHashMap<>();

    public void add(String mobile, Message message) {
        Deque<Message> messages = byMobile.computeIfAbsent(mobile, m -> new ArrayDeque<>());
        synchronized (messages) {
            messages.addFirst(message);
            while (messages.size() > KEEP_PER_MOBILE) {
                messages.removeLast();
            }
        }
    }

    public Optional<Message> latest(String mobile) {
        Deque<Message> messages = byMobile.get(mobile);
        if (messages == null) {
            return Optional.empty();
        }
        synchronized (messages) {
            return Optional.ofNullable(messages.peekFirst());
        }
    }

    public record Message(String messageId, String to, String text, String reference, Instant sentAt) {
        public Message(String messageId, String to, String text, String reference) {
            this(messageId, to, text, reference, Instant.now());
        }
    }
}
