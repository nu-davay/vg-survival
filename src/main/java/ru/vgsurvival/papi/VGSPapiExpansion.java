package ru.vgsurvival.papi;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.core.orchestrator.EventOrchestrator;
import ru.vgsurvival.core.orchestrator.OrchestratorPhase;
import ru.vgsurvival.shard.ShardService;
import ru.vgsurvival.util.ColorUtil;
import ru.vgsurvival.util.TimeUtil;

/**
 * PlaceholderAPI expansion for VGSurvival.
 *
 * <pre>
 *   %vgs_shards%          — player's current shard balance
 *   %vgs_event%           — display name of the running event, or "—"
 *   %vgs_event_id%        — raw event id, or empty string
 *   %vgs_event_timer%     — remaining time as MM:SS, or "—"
 *   %vgs_event_phase%     — orchestrator phase (IDLE / VOTING / PREPARING / RUNNING / COOLDOWN)
 * </pre>
 */
public final class VGSPapiExpansion extends PlaceholderExpansion {

    private final VGSurvivalPlugin  plugin;
    private final EventOrchestrator orchestrator;
    private final ShardService      shardService;

    public VGSPapiExpansion(VGSurvivalPlugin  plugin,
                             EventOrchestrator orchestrator,
                             ShardService      shardService) {
        this.plugin       = plugin;
        this.orchestrator = orchestrator;
        this.shardService = shardService;
    }

    // -------------------------------------------------------------------------

    @Override public @NotNull String getIdentifier() { return "vgs"; }
    @Override public @NotNull String getAuthor()     { return "VGSurvival"; }
    @Override public @NotNull String getVersion()    { return plugin.getDescription().getVersion(); }

    /** Keep the expansion registered after PlaceholderAPI reloads. */
    @Override public boolean persist() { return true; }

    // -------------------------------------------------------------------------

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String identifier) {
        return switch (identifier.toLowerCase()) {

            case "shards" -> {
                if (player == null) yield "0";
                yield String.valueOf(shardService.getBalance(player.getUniqueId()));
            }

            case "event" -> {
                var runner = orchestrator.getCurrentRunner();
                yield runner != null
                        ? ColorUtil.colorize(runner.getEvent().getMeta().getDisplayName())
                        : "—";
            }

            case "event_id" -> {
                var runner = orchestrator.getCurrentRunner();
                yield runner != null ? runner.getEvent().getMeta().getId() : "";
            }

            case "event_timer" -> {
                long secs = orchestrator.getRemainingSeconds();
                yield secs > 0 ? TimeUtil.formatCountdown(secs) : "—";
            }

            case "event_phase" -> orchestrator.getPhase().name();

            default -> null; // unknown placeholder
        };
    }
}
