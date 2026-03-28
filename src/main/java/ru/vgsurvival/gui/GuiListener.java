package ru.vgsurvival.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import ru.vgsurvival.api.voting.VoteOption;
import ru.vgsurvival.core.orchestrator.EventOrchestrator;
import ru.vgsurvival.core.orchestrator.OrchestratorPhase;
import ru.vgsurvival.core.voting.VotingSession;
import ru.vgsurvival.util.ColorUtil;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Handles inventory clicks for the voting menu.
 *
 * Keeps a per-player map of which eventId they voted for so the menu can
 * highlight their choice without exposing raw vote data from VotingSession.
 * Also removes offline votes when a player quits.
 */
public final class GuiListener implements Listener {

    private final EventOrchestrator orchestrator;
    /** playerId → eventId they voted for in the current voting round. */
    private final Map<UUID, String> playerVotes = new HashMap<>();

    public GuiListener(EventOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    // -------------------------------------------------------------------------

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        String title = event.getView().getTitle();
        if (!title.startsWith(VotingMenu.TITLE_PREFIX)) return;

        event.setCancelled(true); // always cancel in our menus

        // Voting is only available when IDLE
        if (orchestrator.getPhase() != OrchestratorPhase.IDLE) return;

        VotingSession session = orchestrator.getCurrentVoting();
        if (session == null) return;

        int slot = event.getRawSlot();
        List<VoteOption> options = session.getOptions();
        if (slot < 0 || slot >= options.size()) return;

        VoteOption chosen = options.get(slot);
        UUID playerId = player.getUniqueId();

        if (session.hasVoted(playerId)) {
            player.sendMessage(ColorUtil.colorize(
                    "&c[Ивенты] &fВы уже проголосовали в этом раунде!"));
            return;
        }

        boolean accepted = orchestrator.castVote(playerId, chosen.eventId());
        if (accepted) {
            playerVotes.put(playerId, chosen.eventId());
            player.sendMessage(ColorUtil.colorize(
                    "&a[Ивенты] &fВы проголосовали за &a" + chosen.displayName() + "&f!"));

            // Refresh the menu if the player is still in IDLE (event didn't launch yet)
            if (orchestrator.getPhase() == OrchestratorPhase.IDLE
                    && orchestrator.getCurrentVoting() != null) {
                refreshMenu(player, orchestrator.getCurrentVoting());
            } else {
                player.closeInventory();
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        playerVotes.remove(uuid);
        orchestrator.removeOfflineVote(uuid);
    }

    /** Returns the eventId the player voted for in the current round, or {@code null}. */
    public String getVotedEventId(UUID playerId) { return playerVotes.get(playerId); }

    /** Call this at the end of each voting round to clear stale vote tracking. */
    public void clearVotes() { playerVotes.clear(); }

    // -------------------------------------------------------------------------

    private void refreshMenu(Player player, VotingSession session) {
        String myVote        = playerVotes.get(player.getUniqueId());
        List<VoteOption> options = session.getOptions();
        int size             = player.getOpenInventory().getTopInventory().getSize();
        int requiredVotes    = orchestrator.getRequiredVotes();

        for (int i = 0; i < options.size(); i++) {
            VoteOption opt   = options.get(i);
            int        votes = session.getVoteCount(opt.eventId());
            boolean    mine  = opt.eventId().equals(myVote);
            ItemStack  item  = VotingMenu.buildOptionItem(opt, votes, true, mine, requiredVotes);
            player.getOpenInventory().getTopInventory().setItem(i, item);
        }
        for (int i = options.size(); i < size; i++) {
            player.getOpenInventory().getTopInventory().setItem(i, VotingMenu.filler());
        }
        player.updateInventory();
    }
}
