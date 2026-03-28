package ru.vgsurvival.api.voting;

import org.bukkit.Material;

/**
 * One selectable option shown to players in the voting menu.
 */
public record VoteOption(
        String eventId,
        String displayName,
        String description,
        Material icon
) {}
