package ru.vgsurvival.api.event;

import org.bukkit.Material;

import java.time.Duration;

/**
 * Immutable descriptor of a game event — its identity, display info,
 * player requirements and timing parameters.
 */
public final class EventMeta {

    private final String id;
    private final String displayName;
    private final String description;
    private final Material icon;
    private final int minPlayers;
    private final Duration prepareDuration;
    private final Duration activeDuration;
    private final Duration cooldownDuration;
    private final boolean allowConsecutive;

    private EventMeta(Builder b) {
        this.id               = b.id;
        this.displayName      = b.displayName;
        this.description      = b.description;
        this.icon             = b.icon;
        this.minPlayers       = b.minPlayers;
        this.prepareDuration  = b.prepareDuration;
        this.activeDuration   = b.activeDuration;
        this.cooldownDuration = b.cooldownDuration;
        this.allowConsecutive = b.allowConsecutive;
    }

    public String   getId()               { return id; }
    public String   getDisplayName()      { return displayName; }
    public String   getDescription()      { return description; }
    public Material getIcon()             { return icon; }
    public int      getMinPlayers()       { return minPlayers; }
    public Duration getPrepareDuration()  { return prepareDuration; }
    public Duration getActiveDuration()   { return activeDuration; }
    public Duration getCooldownDuration() { return cooldownDuration; }
    public boolean  isAllowConsecutive()  { return allowConsecutive; }

    // -------------------------------------------------------------------------

    public static final class Builder {
        private final String id;
        private String   displayName     = "";
        private String   description     = "";
        private Material icon            = Material.PAPER;
        private int      minPlayers      = 0;
        private Duration prepareDuration = Duration.ofSeconds(10);
        private Duration activeDuration  = Duration.ofMinutes(30);
        private Duration cooldownDuration= Duration.ofHours(1);
        private boolean  allowConsecutive= false;

        public Builder(String id) { this.id = id; }

        public Builder displayName(String v)      { this.displayName      = v; return this; }
        public Builder description(String v)      { this.description      = v; return this; }
        public Builder icon(Material v)           { this.icon             = v; return this; }
        public Builder minPlayers(int v)          { this.minPlayers       = v; return this; }
        public Builder prepareDuration(Duration v){ this.prepareDuration  = v; return this; }
        public Builder activeDuration(Duration v) { this.activeDuration   = v; return this; }
        public Builder cooldownDuration(Duration v){this.cooldownDuration = v; return this; }
        public Builder allowConsecutive(boolean v){ this.allowConsecutive = v; return this; }

        public EventMeta build() { return new EventMeta(this); }
    }
}
