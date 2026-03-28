package ru.vgsurvival.gui;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import ru.vgsurvival.api.voting.VoteOption;
import ru.vgsurvival.core.voting.VotingSession;
import ru.vgsurvival.util.ColorUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the voting inventory shown to players via {@code /event vote}.
 *
 * Layout: options fill slots 0–N, the rest shows a "no vote" placeholder.
 * This class only constructs the view — click handling is in {@link GuiListener}.
 */
public final class VotingMenu {

    /** Inventory title prefix — used by GuiListener to identify this menu. */
    public static final String TITLE_PREFIX = ColorUtil.colorize("&8[&6Голосование&8] ");

    private VotingMenu() {}

    // -------------------------------------------------------------------------

    /**
     * Open the voting menu for {@code player}.
     *
     * @param session       the current voting session
     * @param votedEventId  the eventId the player already voted for, or {@code null}
     * @param requiredVotes votes needed to launch an event
     */
    public static void open(Player player, VotingSession session, String votedEventId, int requiredVotes) {
        List<VoteOption> options = session.getOptions();
        int size = Math.max(9, ((options.size() / 9) + 1) * 9);
        Inventory inv = Bukkit.createInventory(null, size, TITLE_PREFIX + "Ивенты");

        boolean voted = votedEventId != null;
        for (int i = 0; i < options.size(); i++) {
            VoteOption opt   = options.get(i);
            int        votes = session.getVoteCount(opt.eventId());
            boolean    mine  = isVotedFor(votedEventId, opt.eventId());
            inv.setItem(i, buildOptionItem(opt, votes, voted, mine, requiredVotes));
        }

        // Fill remaining slots with glass pane
        ItemStack filler = filler();
        for (int i = options.size(); i < size; i++) inv.setItem(i, filler);

        player.openInventory(inv);
    }

    // -------------------------------------------------------------------------

    static ItemStack buildOptionItem(VoteOption opt, int votes, boolean playerAlreadyVoted,
                                     boolean isVotedFor, int requiredVotes) {
        ItemStack item = new ItemStack(opt.icon() != null ? opt.icon() : Material.PAPER);
        ItemMeta  meta = item.getItemMeta();
        if (meta == null) return item;

        meta.setDisplayName(ColorUtil.colorize(opt.displayName()));

        List<String> lore = new ArrayList<>();
        lore.add(ColorUtil.colorize("&7" + opt.description()));
        lore.add("");
        lore.add(ColorUtil.colorize("&fГолосов: &a" + votes + " &8/ &e" + requiredVotes + " &7нужно"));
        lore.add("");

        if (isVotedFor) {
            lore.add(ColorUtil.colorize("&a&l✔ Ваш голос"));
            meta.addEnchant(Enchantment.ARROW_INFINITE, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        } else if (playerAlreadyVoted) {
            lore.add(ColorUtil.colorize("&7Вы уже проголосовали за другой ивент"));
        } else {
            lore.add(ColorUtil.colorize("&eНажмите, чтобы проголосовать"));
        }

        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    static ItemStack filler() {
        ItemStack item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta  meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(" ");
            item.setItemMeta(meta);
        }
        return item;
    }

    private static boolean isVotedFor(String votedEventId, String eventId) {
        return votedEventId != null && votedEventId.equals(eventId);
    }
}
