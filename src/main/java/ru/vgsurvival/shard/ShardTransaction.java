package ru.vgsurvival.shard;

import java.time.Instant;

/**
 * A single entry in a player's shard transaction log.
 *
 * @param amount    positive = earned, negative = spent/lost
 * @param reason    human-readable description of the change
 * @param timestamp when the change occurred (epoch-based)
 */
public record ShardTransaction(long amount, String reason, Instant timestamp) {}
