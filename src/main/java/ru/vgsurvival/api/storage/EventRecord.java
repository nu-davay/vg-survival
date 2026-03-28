package ru.vgsurvival.api.storage;

import java.time.Instant;

/**
 * Immutable record of one completed event run stored in history.
 */
public record EventRecord(
        String eventId,
        String displayName,
        Instant startedAt,
        Instant finishedAt,
        int participantCount,
        boolean forceStopped
) {}
