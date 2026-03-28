package ru.vgsurvival.api.storage;

/**
 * Aggregated per-event statistics for one player across all sessions.
 *
 * @param eventId      the event identifier
 * @param sessions     number of event runs the player participated in
 * @param totalPoints  sum of points / shards earned across all sessions
 * @param totalKills   sum of kills across all sessions
 * @param totalDeaths  sum of deaths across all sessions
 * @param bestStreak   highest kill-streak achieved in any single session
 */
public record PlayerAggregateStat(
        String eventId,
        int    sessions,
        long   totalPoints,
        int    totalKills,
        int    totalDeaths,
        int    bestStreak
) {}
