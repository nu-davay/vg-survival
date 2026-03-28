package ru.vgsurvival.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.storage.PlayerAggregateStat;
import ru.vgsurvival.api.storage.PlayerEventStats;
import ru.vgsurvival.core.event.EventRunner;
import ru.vgsurvival.core.orchestrator.EventOrchestrator;
import ru.vgsurvival.core.orchestrator.OrchestratorPhase;
import ru.vgsurvival.core.storage.StorageService;
import ru.vgsurvival.core.voting.VotingSession;
import ru.vgsurvival.gui.GuiListener;
import ru.vgsurvival.gui.VotingMenu;
import ru.vgsurvival.shard.ShardService;
import ru.vgsurvival.shard.ShardTransaction;
import ru.vgsurvival.util.ColorUtil;
import ru.vgsurvival.util.TimeUtil;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /event — player-facing command.
 *
 * Subcommands:
 *   vote    — open the voting menu (only during voting phase)
 *   status  — show the current event/voting status
 */
public final class PlayerCommand implements CommandExecutor, TabCompleter {

    private static final String PREFIX = ColorUtil.colorize("&8[&6Ивенты&8] ");

    private static final DateTimeFormatter TS_FMT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault());

    private final VGSurvivalPlugin  plugin;
    private final EventOrchestrator orchestrator;
    private final GuiListener       guiListener;
    private final ShardService      shardService;
    private final StorageService    storageService;

    public PlayerCommand(VGSurvivalPlugin  plugin,
                         EventOrchestrator orchestrator,
                         GuiListener       guiListener,
                         ShardService      shardService,
                         StorageService    storageService) {
        this.plugin         = plugin;
        this.orchestrator   = orchestrator;
        this.guiListener    = guiListener;
        this.shardService   = shardService;
        this.storageService = storageService;
    }

    // -------------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Только для игроков.");
            return true;
        }

        String sub = args.length > 0 ? args[0].toLowerCase() : "vote";

        switch (sub) {
            case "vote"   -> doVote(player);
            case "status" -> doStatus(player);
            case "stats"  -> doStats(player, args);
            case "top"    -> doTop(player, args);
            case "shards" -> doShards(player);
            default       -> player.sendMessage(PREFIX + ColorUtil.colorize(
                    "&7/event vote &7| &e/event status &7| &e/event stats [игрок] "
                    + "&7| &e/event top &7| &e/event shards"));
        }
        return true;
    }

    // -------------------------------------------------------------------------

    private void doVote(Player player) {
        OrchestratorPhase phase = orchestrator.getPhase();

        switch (phase) {
            case IDLE -> {
                orchestrator.refreshVotingSession();
                VotingSession session = orchestrator.getCurrentVoting();
                if (session == null || session.getOptions().isEmpty()) {
                    player.sendMessage(PREFIX + ColorUtil.colorize(
                            "&cНет доступных ивентов — все на кулдауне."));
                    return;
                }
                VotingMenu.open(player, session,
                        guiListener.getVotedEventId(player.getUniqueId()),
                        orchestrator.getRequiredVotes());
            }
            case COOLDOWN -> {
                long secs = orchestrator.getCooldownRemainingSeconds();
                player.sendMessage(PREFIX + ColorUtil.colorize(
                        "&cГолосование будет доступно через &f" + secs + " сек&c."));
            }
            case PREPARING, RUNNING -> {
                EventRunner runner = orchestrator.getCurrentRunner();
                if (runner != null) {
                    player.sendMessage(PREFIX + ColorUtil.colorize(
                            "&cСейчас идёт ивент: &f"
                            + runner.getEvent().getMeta().getDisplayName()
                            + "&c. Голосование откроется после его завершения."));
                } else {
                    player.sendMessage(PREFIX + ColorUtil.colorize(
                            "&cСейчас идёт ивент. Голосование недоступно."));
                }
            }
        }
    }

    // /event stats [player]
    private void doStats(Player player, String[] args) {
        UUID targetId;
        String targetName;

        if (args.length >= 2) {
            if (!player.hasPermission("vgsurvival.admin")) {
                player.sendMessage(PREFIX + ColorUtil.colorize("&cНедостаточно прав для просмотра чужой статистики."));
                return;
            }
            @SuppressWarnings("deprecation")
            OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
            targetId   = op.getUniqueId();
            targetName = op.getName() != null ? op.getName() : args[1];
        } else {
            targetId   = player.getUniqueId();
            targetName = player.getName();
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long balance         = shardService.getBalance(targetId);
            PlayerEventStats gen = storageService.getPlayerStats(targetId);
            List<PlayerAggregateStat> byEvent = storageService.getAggregateStats(targetId);

            Bukkit.getScheduler().runTask(plugin, () -> {
                String sep = ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
                player.sendMessage(sep);
                player.sendMessage(ColorUtil.colorize("  &6Статистика &f" + targetName));
                player.sendMessage(ColorUtil.colorize(
                        "  &7Баланс: &e" + balance + " ⬡"
                        + "  &8│ &7Участий: &f" + gen.getTotalParticipations()
                        + "  &8│ &7Голосов: &f" + gen.getTotalVotesCast()));

                if (byEvent.isEmpty()) {
                    player.sendMessage(ColorUtil.colorize("  &7Нет данных по ивентам."));
                } else {
                    for (PlayerAggregateStat s : byEvent) {
                        player.sendMessage(ColorUtil.colorize(
                                "  &6" + s.eventId() + " &8│ &7сессий: &f" + s.sessions()
                                + " &8│ &7убийств: &f" + s.totalKills()
                                + " &8│ &7смертей: &f" + s.totalDeaths()
                                + " &8│ &7очков: &a" + s.totalPoints()
                                + (s.bestStreak() > 0
                                        ? " &8│ &7серия: &e" + s.bestStreak()
                                        : "")));
                    }
                }
                player.sendMessage(sep);
            });
        });
    }

    // /event top [n]
    private void doTop(Player player, String[] args) {
        int limit = 10;
        if (args.length >= 2) {
            try { limit = Math.min(20, Integer.parseInt(args[1])); }
            catch (NumberFormatException ignored) {}
        }
        final int finalLimit = limit;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            var top = shardService.getTopPlayers(finalLimit);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (top.isEmpty()) {
                    player.sendMessage(PREFIX + ColorUtil.colorize("&7Нет данных."));
                    return;
                }
                player.sendMessage(ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"));
                player.sendMessage(ColorUtil.colorize("  &6Топ &f" + finalLimit + " &6игроков по осколкам"));
                int rank = 1;
                for (var entry : top) {
                    String medal = switch (rank) {
                        case 1 -> "&6#1";
                        case 2 -> "&7#2";
                        case 3 -> "&c#3";
                        default -> "&8#" + rank;
                    };
                    String name = Bukkit.getOfflinePlayer(entry.getKey()).getName();
                    if (name == null) name = entry.getKey().toString().substring(0, 8);
                    player.sendMessage(ColorUtil.colorize(
                            "  " + medal + " &f" + name + " &8— &e" + entry.getValue() + " ⬡"));
                    rank++;
                }
                player.sendMessage(ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"));
            });
        });
    }

    // /event shards  — последние транзакции по осколкам
    private void doShards(Player player) {
        UUID uuid = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long balance = shardService.getBalance(uuid);
            List<ShardTransaction> txs = shardService.getTransactions(uuid, 10);
            Bukkit.getScheduler().runTask(plugin, () -> {
                player.sendMessage(ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"));
                player.sendMessage(ColorUtil.colorize(
                        "  &6Осколки &8│ &7Баланс: &e" + balance + " ⬡"));
                if (txs.isEmpty()) {
                    player.sendMessage(ColorUtil.colorize("  &7Нет транзакций."));
                } else {
                    for (ShardTransaction tx : txs) {
                        String sign   = tx.amount() >= 0 ? "&a+" : "&c";
                        String ts     = TS_FMT.format(tx.timestamp());
                        player.sendMessage(ColorUtil.colorize(
                                "  &8" + ts + " " + sign + tx.amount() + " ⬡  &7" + tx.reason()));
                    }
                }
                player.sendMessage(ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"));
            });
        });
    }

    private void doStatus(Player player) {
        OrchestratorPhase phase = orchestrator.getPhase();

        switch (phase) {
            case IDLE -> {
                VotingSession session = orchestrator.getCurrentVoting();
                if (session != null && !session.getOptions().isEmpty()) {
                    int total = session.getTotalVotes();
                    int req   = orchestrator.getRequiredVotes();
                    player.sendMessage(PREFIX + ColorUtil.colorize(
                            "&aГолосование активно! &fГолосов: &e" + total
                            + " &7/ &e" + req + " нужно &7| &e/event vote"));
                } else {
                    player.sendMessage(PREFIX + ColorUtil.colorize(
                            "&7Нет доступных ивентов — все на кулдауне."));
                }
            }
            case PREPARING, RUNNING -> {
                EventRunner runner = orchestrator.getCurrentRunner();
                if (runner != null) {
                    long remaining = orchestrator.getRemainingSeconds();
                    player.sendMessage(PREFIX + ColorUtil.colorize(
                            "&fТекущий ивент: &a" + runner.getEvent().getMeta().getDisplayName()
                            + " &7| &fОсталось: &e" + TimeUtil.formatCountdown(remaining)));
                }
            }
            case COOLDOWN -> {
                long secs = orchestrator.getCooldownRemainingSeconds();
                player.sendMessage(PREFIX + ColorUtil.colorize(
                        "&fГолосование будет доступно через &e" + secs + " сек&f."));
            }
        }
    }

    // -------------------------------------------------------------------------

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (args.length == 1) {
            return List.of("vote", "status", "stats", "top", "shards").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    .toList();
        }
        return List.of();
    }
}
