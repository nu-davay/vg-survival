package ru.vgsurvival.core.schedule;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * An immutable descriptor for one scheduled event trigger.
 *
 * @param id      database row id (0 if not yet persisted)
 * @param eventId the event to auto-start
 * @param time    wall-clock time (server JVM timezone)
 */
public record ScheduleEntry(int id, String eventId, LocalTime time) {

    public static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm");

    /** Returns the time as a {@code "HH:mm"} string. */
    public String timeFormatted() {
        return time.format(FMT);
    }
}
