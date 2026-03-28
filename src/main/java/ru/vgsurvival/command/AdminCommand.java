package ru.vgsurvival.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.event.GameEvent;
import ru.vgsurvival.api.storage.EventRecord;
import ru.vgsurvival.core.orchestrator.EventOrchestrator;
import ru.vgsurvival.core.registry.EventRegistry;
import ru.vgsurvival.core.schedule.ScheduleEntry;
import ru.vgsurvival.core.schedule.ScheduleService;
import ru.vgsurvival.core.storage.StorageService;
import ru.vgsurvival.events.judgment.JudgmentRegionRepository;
import ru.vgsurvival.util.ColorUtil;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * /vgevent — admin command for managing the event engine.
 *
 * Subcommands:
 *   status                  — show orchestrator phase, current event, active cooldowns
 *   list                    — list all registered events with cooldown status
 *   start <id>              — force-start an event, skipping voting
 *   stop                    — force-stop the currently running event
 *   vote start              — force-open voting immediately
 *   vote end                — force-close current voting
 *   cooldown clear <id>     — clear cooldown for an event
 *   history [n]             — show last N completed events (default 5)
 */
public final class AdminCommand implements CommandExecutor, TabCompleter {

    private static final String PERM    = "vgsurvival.admin";
    private static final String PREFIX  = ColorUtil.colorize("&8[&6VGEvents&8] ");
    private static final DateTimeFormatter DT_FMT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault());

    private final VGSurvivalPlugin         plugin;
    private final EventOrchestrator        orchestrator;
    private final EventRegistry            registry;
    private final StorageService           storage;
    private final ScheduleService          scheduleService;
    private final JudgmentRegionRepository regionRepo;

    public AdminCommand(VGSurvivalPlugin         plugin,
                        EventOrchestrator        orchestrator,
                        EventRegistry            registry,
                        StorageService           storage,
                        ScheduleService          scheduleService,
                        JudgmentRegionRepository regionRepo) {
        this.plugin          = plugin;
        this.orchestrator    = orchestrator;
        this.registry        = registry;
        this.storage         = storage;
        this.scheduleService = scheduleService;
        this.regionRepo      = regionRepo;
    }

    // =========================================================================
    // Executor
    // =========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERM)) {
            sender.sendMessage(PREFIX + ColorUtil.colorize("&cНедостаточно прав."));
            return true;
        }
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "status"   -> doStatus(sender);
            case "list"     -> doList(sender);
            case "start"    -> doStart(sender, args);
            case "stop"     -> doStop(sender);
            case "vote"     -> doVote(sender, args);
            case "cooldown" -> doCooldown(sender, args);
            case "history"  -> doHistory(sender, args);
            case "schedule" -> doSchedule(sender, args);
            case "regions"  -> doRegions(sender, args);
            case "reload"   -> doReload(sender);
            default         -> sendHelp(sender);
        }
        return true;
    }

    // =========================================================================
    // Subcommands
    // =========================================================================

    private void doStatus(CommandSender s) {
        s.sendMessage(PREFIX + ColorUtil.colorize("&fФаза: &e" + orchestrator.getPhase()));

        var runner = orchestrator.getCurrentRunner();
        if (runner != null) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&fИвент: &a"
                    + runner.getEvent().getMeta().getDisplayName()
                    + " &7(" + runner.getState() + ")"));
        }

        var voting = orchestrator.getCurrentVoting();
        if (voting != null) {
            s.sendMessage(PREFIX + ColorUtil.colorize(
                    "&fГолосование: &a" + voting.getTotalVotes() + " голосов"));
        }

        String last = orchestrator.getLastEventId();
        if (last != null) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&fПоследний ивент: &7" + last));
        }
    }

    private void doList(CommandSender s) {
        s.sendMessage(PREFIX + ColorUtil.colorize("&fЗарегистрированные ивенты:"));
        int online = org.bukkit.Bukkit.getOnlinePlayers().size();

        for (GameEvent event : registry.getAll()) {
            String id      = event.getMeta().getId();
            boolean cd     = registry.isOnCooldown(id);
            boolean enough = event.getMeta().getMinPlayers() <= online;

            String status;
            if (cd) {
                long secsLeft = registry.getCooldownExpiry(id)
                        .map(exp -> Duration.between(Instant.now(), exp).getSeconds())
                        .orElse(0L);
                status = ColorUtil.colorize("&c[cooldown " + secsLeft + "s]");
            } else if (!enough) {
                status = ColorUtil.colorize("&e[мало игроков: " + event.getMeta().getMinPlayers() + "+]");
            } else {
                status = ColorUtil.colorize("&a[доступен]");
            }

            s.sendMessage(ColorUtil.colorize("  &7" + id + " &f" + event.getMeta().getDisplayName()
                    + " " + status));
        }
    }

    private void doStart(CommandSender s, String[] args) {
        if (args.length < 2) { s.sendMessage(PREFIX + "Использование: /vgevent start <id>"); return; }
        String id = args[1];
        if (!registry.get(id).isPresent()) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&cИвент &f'" + id + "' &cне найден."));
            return;
        }
        boolean ok = orchestrator.adminForceStart(id);
        if (ok) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&aИвент &f'" + id + "' &aзапущен."));
        } else {
            s.sendMessage(PREFIX + ColorUtil.colorize("&cСейчас уже идёт ивент или идёт подготовка. Сначала /vgevent stop."));
        }
    }

    private void doStop(CommandSender s) {
        boolean ok = orchestrator.adminForceStop();
        if (ok) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&aИвент принудительно остановлен."));
        } else {
            s.sendMessage(PREFIX + ColorUtil.colorize("&cСейчас нет активного ивента."));
        }
    }

    private void doVote(CommandSender s, String[] args) {
        if (args.length < 2) { sendHelp(s); return; }
        switch (args[1].toLowerCase()) {
            case "start" -> {
                orchestrator.adminForceVoting();
                s.sendMessage(PREFIX + ColorUtil.colorize("&aГолосование открыто принудительно."));
            }
            case "end" -> {
                if (!orchestrator.adminCloseVoting()) {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&cГолосование сейчас не идёт."));
                } else {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&aГолосование завершено принудительно."));
                }
            }
            default -> sendHelp(s);
        }
    }

    private void doCooldown(CommandSender s, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("clear")) { sendHelp(s); return; }
        String id = args[2];
        if (!registry.get(id).isPresent()) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&cИвент &f'" + id + "' &cне найден."));
            return;
        }
        registry.clearCooldown(id);
        s.sendMessage(PREFIX + ColorUtil.colorize("&aКулдаун для &f'" + id + "' &aсброшен."));
    }

    private void doHistory(CommandSender s, String[] args) {
        int n = 5;
        if (args.length >= 2) {
            try { n = Integer.parseInt(args[1]); } catch (NumberFormatException ignored) {}
        }
        List<EventRecord> records = storage.getLastRecords(n);
        if (records.isEmpty()) {
            s.sendMessage(PREFIX + ColorUtil.colorize("&7История пуста."));
            return;
        }
        s.sendMessage(PREFIX + ColorUtil.colorize("&fПоследние ивенты:"));
        for (EventRecord r : records) {
            String started = DT_FMT.format(r.startedAt());
            long   dur     = Duration.between(r.startedAt(), r.finishedAt()).getSeconds() / 60;
            s.sendMessage(ColorUtil.colorize(
                    "  &7" + started + " &f" + r.displayName()
                            + " &7(" + dur + "мин, " + r.participantCount() + " игр."
                            + (r.forceStopped() ? ", &cпрерван&7" : "") + ")"));
        }
    }

    // -------------------------------------------------------------------------
    // reload subcommand
    // -------------------------------------------------------------------------

    private void doReload(CommandSender s) {
        plugin.reloadPlugin();
        s.sendMessage(PREFIX + ColorUtil.colorize("&aКонфиг перезагружен. Ивенты обновлены."));
    }

    // -------------------------------------------------------------------------
    // regions subcommand  (/vgevent regions list|add <id>|remove <id>)
    // -------------------------------------------------------------------------

    private void doRegions(CommandSender s, String[] args) {
        String sub = args.length >= 2 ? args[1].toLowerCase() : "list";

        switch (sub) {
            case "list" -> {
                var regions = regionRepo.getAll();
                if (regions.isEmpty()) {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&7Список регионов пуст."));
                    return;
                }
                s.sendMessage(PREFIX + ColorUtil.colorize("&fРегионы Судного часа (&e" + regions.size() + "&f):"));
                for (String id : regions) {
                    s.sendMessage(ColorUtil.colorize("  &7- &e" + id));
                }
            }
            case "add" -> {
                if (args.length < 3) {
                    s.sendMessage(PREFIX + "Использование: /vgevent regions add <regionId>");
                    return;
                }
                String id = args[2];
                if (regionRepo.add(id)) {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&aРегион &f'" + id + "' &aдобавлен."));
                } else {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&eРегион &f'" + id + "' &eуже в списке."));
                }
            }
            case "remove" -> {
                if (args.length < 3) {
                    s.sendMessage(PREFIX + "Использование: /vgevent regions remove <regionId>");
                    return;
                }
                String id = args[2];
                if (regionRepo.remove(id)) {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&aРегион &f'" + id + "' &aудалён."));
                } else {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&cРегион &f'" + id + "' &cне найден в списке."));
                }
            }
            default -> s.sendMessage(PREFIX + ColorUtil.colorize(
                    "&7Подкоманды: &elist &7| &eadd <id> &7| &eremove <id>"));
        }
    }

    // -------------------------------------------------------------------------
    // schedule subcommand
    // -------------------------------------------------------------------------

    /**
     * /vgevent schedule list
     * /vgevent schedule add   <eventId> <HH:mm>
     * /vgevent schedule remove <eventId> <HH:mm>
     * /vgevent schedule clear  <eventId>
     */
    private void doSchedule(CommandSender s, String[] args) {
        String sub = args.length >= 2 ? args[1].toLowerCase() : "list";

        switch (sub) {
            case "list" -> {
                List<ScheduleEntry> all = scheduleService.getAll();
                if (all.isEmpty()) {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&7Расписание пусто."));
                    return;
                }
                s.sendMessage(PREFIX + ColorUtil.colorize("&fРасписание ивентов:"));
                String lastEvent = null;
                for (ScheduleEntry e : all) {
                    if (!e.eventId().equals(lastEvent)) {
                        lastEvent = e.eventId();
                        String name = registry.get(e.eventId())
                                .map(ev -> ev.getMeta().getDisplayName())
                                .orElse(e.eventId());
                        s.sendMessage(ColorUtil.colorize("  &6" + e.eventId()
                                + " &7(" + name + ")"));
                    }
                    s.sendMessage(ColorUtil.colorize("    &e" + e.timeFormatted()));
                }
            }
            case "add" -> {
                if (args.length < 4) {
                    s.sendMessage(PREFIX + "Использование: /vgevent schedule add <id> <HH:mm>");
                    return;
                }
                String eventId = args[2];
                if (!registry.get(eventId).isPresent()) {
                    s.sendMessage(PREFIX + ColorUtil.colorize("&cИвент &f'" + eventId + "' &cне найден."));
                    return;
                }
                LocalTime time = parseTime(s, args[3]);
                if (time == null) return;

                scheduleService.addEntry(eventId, time);
                s.sendMessage(PREFIX + ColorUtil.colorize(
                        "&aДобавлено: &f" + eventId + " &7в &e" + args[3]));
            }
            case "remove" -> {
                if (args.length < 4) {
                    s.sendMessage(PREFIX + "Использование: /vgevent schedule remove <id> <HH:mm>");
                    return;
                }
                String eventId = args[2];
                LocalTime time = parseTime(s, args[3]);
                if (time == null) return;

                boolean ok = scheduleService.removeEntry(eventId, time);
                if (ok) {
                    s.sendMessage(PREFIX + ColorUtil.colorize(
                            "&aУдалено: &f" + eventId + " &7в &e" + args[3]));
                } else {
                    s.sendMessage(PREFIX + ColorUtil.colorize(
                            "&cЗапись &f" + eventId + " " + args[3] + " &cне найдена."));
                }
            }
            case "clear" -> {
                if (args.length < 3) {
                    s.sendMessage(PREFIX + "Использование: /vgevent schedule clear <id>");
                    return;
                }
                String eventId = args[2];
                int removed = scheduleService.clearEvent(eventId);
                if (removed > 0) {
                    s.sendMessage(PREFIX + ColorUtil.colorize(
                            "&aОчищено &f" + removed + " &aзаписей для &f" + eventId + "."));
                } else {
                    s.sendMessage(PREFIX + ColorUtil.colorize(
                            "&7Расписание для &f" + eventId + " &7уже пусто."));
                }
            }
            default -> {
                s.sendMessage(PREFIX + ColorUtil.colorize(
                        "&7Подкоманды: &elist &7| &eadd &7| &eremove &7| &eclear"));
            }
        }
    }

    /** Parse {@code "HH:mm"} and send an error message if invalid. */
    private LocalTime parseTime(CommandSender s, String raw) {
        try {
            return LocalTime.parse(raw, ScheduleEntry.FMT);
        } catch (DateTimeParseException e) {
            s.sendMessage(PREFIX + ColorUtil.colorize(
                    "&cНеверный формат времени: &f" + raw + " &c(ожидается HH:mm, например &f20:00&c)"));
            return null;
        }
    }

    // -------------------------------------------------------------------------

    private void sendHelp(CommandSender s) {
        s.sendMessage(PREFIX + ColorUtil.colorize("&fКоманды:"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent status"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent list"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent start <id>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent stop"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent vote start|end"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent cooldown clear <id>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent history [n]"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent schedule list"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent schedule add <id> <HH:mm>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent schedule remove <id> <HH:mm>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent schedule clear <id>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent regions list"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent regions add <regionId>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent regions remove <regionId>"));
        s.sendMessage(ColorUtil.colorize("  &e/vgevent reload"));
    }

    // =========================================================================
    // Tab Completer
    // =========================================================================

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (!sender.hasPermission(PERM)) return List.of();
        List<String> out = new ArrayList<>();

        if (args.length == 1) {
            out.addAll(List.of("status", "list", "start", "stop",
                    "vote", "cooldown", "history", "schedule", "regions", "reload"));
        } else if (args.length == 2) {
            switch (args[0].toLowerCase()) {
                case "start"    -> registry.getAll().forEach(e -> out.add(e.getMeta().getId()));
                case "vote"     -> out.addAll(List.of("start", "end"));
                case "cooldown" -> out.add("clear");
                case "schedule" -> out.addAll(List.of("list", "add", "remove", "clear"));
                case "regions"  -> out.addAll(List.of("list", "add", "remove"));
            }
        } else if (args.length == 3) {
            switch (args[0].toLowerCase()) {
                case "cooldown" -> {
                    if (args[1].equalsIgnoreCase("clear"))
                        registry.getAll().forEach(e -> out.add(e.getMeta().getId()));
                }
                case "schedule" -> {
                    if (List.of("add", "remove", "clear").contains(args[1].toLowerCase()))
                        registry.getAll().forEach(e -> out.add(e.getMeta().getId()));
                }
                case "regions" -> {
                    if (args[1].equalsIgnoreCase("remove"))
                        out.addAll(regionRepo.getAll());
                }
            }
        } else if (args.length == 4 && args[0].equalsIgnoreCase("schedule")) {
            // suggest existing times for the given event when removing
            if (args[1].equalsIgnoreCase("remove")) {
                scheduleService.getForEvent(args[2])
                        .forEach(e -> out.add(e.timeFormatted()));
            } else if (args[1].equalsIgnoreCase("add")) {
                out.addAll(List.of("08:00", "12:00", "18:00", "20:00", "22:00"));
            }
        }

        String filter = args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(filter));
        return out;
    }
}
