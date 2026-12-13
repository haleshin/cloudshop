package io.github.haleshin.cloudshop.cosmos;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Timestamps as stored: always {@code 2026-12-13T10:15:30.123Z}, with exactly three fraction digits.
 * A fixed width makes text order equal time order, which {@code ORDER BY c.createdAt} relies on.
 * ({@code Instant.toString()} drops zero fractions, and {@code "...30Z"} would sort after {@code "...30.5Z"}.)
 */
public final class Timestamps {

    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private Timestamps() {
    }

    public static String format(Instant instant) {
        return FORMAT.format(instant);
    }
}
