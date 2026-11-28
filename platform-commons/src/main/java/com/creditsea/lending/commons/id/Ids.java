package com.creditsea.lending.commons.id;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * Generates RFC 9562 UUID version 7 identifiers.
 *
 * <p>UUIDv7 puts a millisecond timestamp in the most significant bits, so new rows land at the end
 * of InnoDB's clustered index instead of at random pages (as UUIDv4 would), while the IDs stay
 * opaque, globally unique and safe to expose across services.
 */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    /** A new UUIDv7 in canonical 36-character form. */
    public static String newId() {
        return newUuid().toString();
    }

    /** A new UUIDv7. */
    public static UUID newUuid() {
        long timestamp = System.currentTimeMillis();
        long randA = RANDOM.nextInt(1 << 12);          // 12 random bits
        long randB = RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL; // 62 random bits

        long msb = (timestamp << 16) | (0x7L << 12) | randA; // 48-bit time | version 7 | rand_a
        long lsb = (0x2L << 62) | randB;                       // variant 0b10 | rand_b
        return new UUID(msb, lsb);
    }
}
