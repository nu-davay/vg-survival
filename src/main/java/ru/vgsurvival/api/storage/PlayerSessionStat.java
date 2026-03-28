package ru.vgsurvival.api.storage;

import java.util.UUID;

/**
 * Per-player statistics for a single event session.
 * Collected at the end of each event run and persisted to {@code event_session_stats}.
 *
 * <ul>
 *   <li>{@code points}    — shards earned / zone points scored during this run</li>
 *   <li>{@code kills}     — player kills credited to this player</li>
 *   <li>{@code deaths}    — times this player died during the event</li>
 *   <li>{@code maxStreak} — highest consecutive kill streak (0 if not tracked)</li>
 * </ul>
 */
public record PlayerSessionStat(
        UUID playerId,
        long points,
        int  kills,
        int  deaths,
        int  maxStreak
) {}
