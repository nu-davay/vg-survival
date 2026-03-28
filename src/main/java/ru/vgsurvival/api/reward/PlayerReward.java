package ru.vgsurvival.api.reward;

import java.util.List;
import java.util.UUID;

/**
 * A bundle of rewards to grant to one specific player.
 */
public record PlayerReward(UUID playerId, List<Reward> rewards) {}
