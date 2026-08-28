package com.strillos.cyclemc.commands;

import com.strillos.cyclemc.CyclePlugin;
import com.strillos.cyclemc.data.CycleData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class CycleCommandExecutor implements CommandExecutor, TabCompleter {

    private final CyclePlugin plugin;
    private final Map<UUID, Long> lastTpTime = new HashMap<>();
    private final Map<UUID, Long> pendingNextConfirm = new HashMap<>();
    private static final long NEXT_CONFIRM_WINDOW_MS = 30_000;

    public CycleCommandExecutor(CyclePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) return handleInfo(sender);

        return switch (args[0].toLowerCase()) {
            case "help"           -> handleHelp(sender);
            case "info", "status" -> handleInfo(sender);
            case "list"           -> handleList(sender);
            case "claim"          -> handleClaim(sender, args);
            case "tp"             -> handleTp(sender, args);
            case "next"           -> handleNext(sender, args);
            case "reload"         -> handleReload(sender);
            case "exclusive"      -> handleExclusive(sender, args);
            case "confirm"        -> handleConfirm(sender, args);
            case "milestones"     -> handleMilestones(sender, args);
            case "advancements"   -> handleAdvancements(sender, args);
            case "name"           -> handleSetName(sender, args);
            case "loginmsg"       -> handleSetLoginMsg(sender, args);
            case "setcooldown"    -> handleSetCooldown(sender, args);
            default -> {
                sender.sendMessage(Component.text("Unknown subcommand. Type /cycle help for a list of commands.")
                    .color(NamedTextColor.RED));
                yield true;
            }
        };
    }

    private boolean handleHelp(CommandSender sender) {
        boolean isAdmin = sender.hasPermission("cyclemc.admin");
        sender.sendMessage(Component.text("=== CycleMC Help ===").color(NamedTextColor.GOLD));
        sender.sendMessage(helpLine("/cycle info",               "Show current cycle, spawn, and time remaining."));
        sender.sendMessage(helpLine("/cycle list",               "List all cycles with dates."));
        sender.sendMessage(helpLine("/cycle tp [cycle]",         "Teleport to a cycle's spawn. Defaults to current."));
        sender.sendMessage(helpLine("/cycle claim [cycle]",      "Reclaim your archived inventory from a past cycle."));
        sender.sendMessage(helpLine("/cycle milestones [cycle]", "Show global and personal milestones for a cycle."));
        sender.sendMessage(helpLine("/cycle advancements [cycle] [page]", "List your archived advancements for a cycle."));
        if (isAdmin) {
            sender.sendMessage(Component.text("-- Admin --").color(NamedTextColor.DARK_GRAY));
            sender.sendMessage(helpLine("/cycle next [confirm]",        "Skip the current cycle immediately (requires confirmation)."));
            sender.sendMessage(helpLine("/cycle confirm [cancel]",      "Pre-approve the natural cycle end, or cancel it."));
            sender.sendMessage(helpLine("/cycle exclusive [start|end]", "Check or force-toggle the exclusive period."));
            sender.sendMessage(helpLine("/cycle name <cycle> <name>",    "Set a display name for a cycle."));
            sender.sendMessage(helpLine("/cycle loginmsg <cycle> <msg>", "Set the login message shown each time players join."));
            sender.sendMessage(helpLine("/cycle setcooldown <seconds>",  "Set the /cycle tp cooldown (0 to disable)."));
            sender.sendMessage(helpLine("/cycle reload",                  "Reload config.yml."));
        }
        return true;
    }

    private static Component helpLine(String usage, String description) {
        return Component.text(usage).color(NamedTextColor.YELLOW)
            .append(Component.text(" — " + description).color(NamedTextColor.GRAY));
    }

    private boolean handleInfo(CommandSender sender) {
        int current = plugin.getCycleManager().getCurrentCycleNumber();
        CycleData cd = plugin.getCycleManager().getCurrentCycle();
        long remaining = plugin.getCycleManager().getTimeRemainingMillis();

        long days  = TimeUnit.MILLISECONDS.toDays(remaining);
        long hours = TimeUnit.MILLISECONDS.toHours(remaining) % 24;

        String displayName = cd != null ? cd.getDisplayName() : "Cycle " + current;
        sender.sendMessage(Component.text("=== CycleMC ===").color(NamedTextColor.GOLD));
        sender.sendMessage(Component.text("Cycle: ").color(NamedTextColor.YELLOW)
            .append(Component.text(displayName).color(NamedTextColor.WHITE)));
        if (cd != null) {
            sender.sendMessage(Component.text("Spawn:  ").color(NamedTextColor.YELLOW)
                .append(Component.text(cd.getSpawnX() + ", " + cd.getSpawnZ()).color(NamedTextColor.WHITE)));
        }
        if (plugin.getCycleManager().isCycleEndPending()) {
            sender.sendMessage(Component.text("Status: ").color(NamedTextColor.YELLOW)
                .append(Component.text("Waiting for admin confirmation (/cycle confirm)")
                    .color(NamedTextColor.GOLD)));
        } else {
            sender.sendMessage(Component.text("Ends in: ").color(NamedTextColor.YELLOW)
                .append(Component.text(days + "d " + hours + "h").color(NamedTextColor.WHITE))
                .append(plugin.getCycleManager().isCyclePreConfirmed()
                    ? Component.text("  (end confirmed)").color(NamedTextColor.GREEN)
                    : Component.empty()));
        }
        return true;
    }

    private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("yyyy-MM-dd");

    private boolean handleList(CommandSender sender) {
        Map<Integer, CycleData> all = plugin.getCycleManager().getAllCycles();
        int current = plugin.getCycleManager().getCurrentCycleNumber();
        long durationMs = plugin.getCycleManager().getCycleDurationMillis();

        sender.sendMessage(Component.text("=== All Cycles ===").color(NamedTextColor.GOLD));
        for (Map.Entry<Integer, CycleData> e : all.entrySet()) {
            CycleData cd = e.getValue();
            boolean isCurrent = e.getKey() == current;

            String start = DATE_FMT.format(new Date(cd.getStartTimeMillis()));

            CycleData next = all.get(e.getKey() + 1);
            String end = next != null
                ? DATE_FMT.format(new Date(next.getStartTimeMillis()))
                : isCurrent ? DATE_FMT.format(new Date(cd.getStartTimeMillis() + durationMs)) : "?";

            String label = cd.getDisplayName()
                + "  [" + start + " → " + end + "]"
                + (isCurrent ? " (current)" : "");

            sender.sendMessage(Component.text(label)
                .color(isCurrent ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        }
        return true;
    }

    private boolean handleClaim(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can claim inventories.");
            return true;
        }

        if (plugin.getCycleManager().isExclusivePeriodActive()) {
            player.sendMessage(Component.text("The exclusive period is active! Claims unlock once the Ender Dragon is slain.")
                .color(NamedTextColor.RED));
            return true;
        }

        if (args.length < 2) {
            List<Integer> claimable = plugin.getCycleManager().getClaimableCycles(player.getUniqueId());
            if (claimable.isEmpty()) {
                player.sendMessage(Component.text("You have no archived inventories to claim.").color(NamedTextColor.YELLOW));
            } else {
                player.sendMessage(Component.text("Claimable cycles: " + claimable).color(NamedTextColor.YELLOW));
                player.sendMessage(Component.text("Use /cycle claim <number>").color(NamedTextColor.GRAY));
            }
            return true;
        }

        try {
            int cycle = Integer.parseInt(args[1]);
            if (cycle == plugin.getCycleManager().getCurrentCycleNumber()) {
                player.sendMessage(Component.text("You cannot claim from the current cycle.").color(NamedTextColor.RED));
                return true;
            }
            boolean ok = plugin.getCycleManager().claimCycleInventory(player, cycle);
            if (ok) {
                player.sendMessage(Component.text("Cycle " + cycle + " inventory restored! Overflow dropped at your feet.")
                    .color(NamedTextColor.GREEN));
            } else {
                player.sendMessage(Component.text("No archived inventory found for Cycle " + cycle + ".")
                    .color(NamedTextColor.RED));
            }
        } catch (NumberFormatException e) {
            player.sendMessage(Component.text("Please provide a valid cycle number.").color(NamedTextColor.RED));
        }
        return true;
    }

    private boolean handleTp(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can teleport.");
            return true;
        }

        int targetCycle;
        if (args.length < 2 || args[1].equalsIgnoreCase("current")) {
            targetCycle = plugin.getCycleManager().getCurrentCycleNumber();
        } else {
            try {
                targetCycle = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                player.sendMessage(Component.text("Please provide a valid cycle number or 'current'.").color(NamedTextColor.RED));
                return true;
            }
        }

        if (targetCycle != plugin.getCycleManager().getCurrentCycleNumber()
                && plugin.getCycleManager().isExclusivePeriodActive()) {
            player.sendMessage(Component.text("The exclusive period is active! Past-cycle teleports unlock once the Ender Dragon is slain.")
                .color(NamedTextColor.RED));
            return true;
        }

        // Cooldown check — admins bypass it
        if (!player.hasPermission("cyclemc.admin")) {
            int cooldownSecs = plugin.getConfig().getInt("tp-cooldown-seconds", 0);
            if (cooldownSecs > 0) {
                Long last = lastTpTime.get(player.getUniqueId());
                if (last != null) {
                    long remainingMs = cooldownSecs * 1000L - (System.currentTimeMillis() - last);
                    if (remainingMs > 0) {
                        player.sendMessage(Component.text("You can teleport again in " + formatCooldown(remainingMs) + ".")
                            .color(NamedTextColor.RED));
                        return true;
                    }
                }
                lastTpTime.put(player.getUniqueId(), System.currentTimeMillis());
            }
        }

        Location loc = plugin.getCycleManager().getCycleSpawnLocation(targetCycle);
        if (loc == null) {
            player.sendMessage(Component.text("Cycle " + targetCycle + " not found.").color(NamedTextColor.RED));
            return true;
        }

        player.teleport(loc);
        player.sendMessage(Component.text("Teleported to Cycle " + targetCycle + " spawn.").color(NamedTextColor.GREEN));
        return true;
    }

    private static String formatCooldown(long ms) {
        long secs = ms / 1000;
        long m = secs / 60;
        long s = secs % 60;
        return m > 0 ? m + "m " + s + "s" : s + "s";
    }

    private boolean handleNext(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }

        UUID key = sender instanceof Player p ? p.getUniqueId() : new UUID(0, 0);
        boolean isConfirm = args.length >= 2 && args[1].equalsIgnoreCase("confirm");

        Long pendingAt = pendingNextConfirm.get(key);
        boolean hasPending = pendingAt != null && System.currentTimeMillis() - pendingAt < NEXT_CONFIRM_WINDOW_MS;

        if (isConfirm) {
            if (!hasPending) {
                sender.sendMessage(Component.text("No pending /cycle next to confirm, or it timed out. Run /cycle next first.")
                    .color(NamedTextColor.RED));
                return true;
            }
            pendingNextConfirm.remove(key);
            sender.sendMessage(Component.text("Confirmed — initiating cycle transition now.").color(NamedTextColor.GOLD));
            plugin.getCycleManager().startNewCycle();
            return true;
        }

        int current = plugin.getCycleManager().getCurrentCycleNumber();
        pendingNextConfirm.put(key, System.currentTimeMillis());
        sender.sendMessage(Component.text("⚠ This will force-end Cycle " + current + " for all players.")
            .color(NamedTextColor.RED));
        sender.sendMessage(Component.text("Run /cycle next confirm within 30s to proceed.")
            .color(NamedTextColor.YELLOW));
        return true;
    }

    private boolean handleConfirm(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("cancel")) {
            boolean cancelled = plugin.getCycleManager().cancelCycleEnd();
            if (cancelled) {
                sender.sendMessage(Component.text("Cycle transition cancelled. The cycle will continue running.")
                    .color(NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("There is no pending or pre-confirmed transition to cancel.")
                    .color(NamedTextColor.YELLOW));
            }
            return true;
        }
        plugin.getCycleManager().confirmCycleEnd();
        return true;
    }

    private boolean handleExclusive(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }

        boolean active = plugin.getCycleManager().isExclusivePeriodActive();

        if (args.length < 2) {
            sender.sendMessage(Component.text("Exclusive period: " + (active ? "ACTIVE" : "INACTIVE"))
                .color(active ? NamedTextColor.RED : NamedTextColor.GREEN));
            if (active) {
                sender.sendMessage(Component.text("Use /cycle exclusive end to force-end it.").color(NamedTextColor.GRAY));
            } else {
                sender.sendMessage(Component.text("Use /cycle exclusive start to force-start it.").color(NamedTextColor.GRAY));
            }
            return true;
        }

        switch (args[1].toLowerCase()) {
            case "end" -> {
                if (!active) {
                    sender.sendMessage(Component.text("No exclusive period is currently active.").color(NamedTextColor.YELLOW));
                } else {
                    plugin.getCycleManager().endExclusivePeriod();
                    sender.sendMessage(Component.text("Exclusive period force-ended.").color(NamedTextColor.GREEN));
                }
            }
            case "start" -> {
                plugin.getCycleManager().startExclusivePeriod();
                sender.sendMessage(Component.text("Exclusive period force-started.").color(NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Usage: /cycle exclusive [start|end]").color(NamedTextColor.RED));
        }
        return true;
    }

    private boolean handleMilestones(CommandSender sender, String[] args) {
        int cycle;
        UUID target;

        if (sender instanceof Player player && args.length < 2) {
            cycle = plugin.getCycleManager().getCurrentCycleNumber();
            target = player.getUniqueId();
        } else if (args.length >= 2) {
            try {
                cycle = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Usage: /cycle milestones [cycle]").color(NamedTextColor.RED));
                return true;
            }
            target = sender instanceof Player p ? p.getUniqueId() : null;
        } else {
            sender.sendMessage(Component.text("Usage: /cycle milestones [cycle]").color(NamedTextColor.RED));
            return true;
        }

        sender.sendMessage(Component.text("=== Cycle " + cycle + " Milestones ===").color(NamedTextColor.GOLD));

        // Global milestones
        Map<String, Long> global = plugin.getCycleManager().getGlobalMilestones(cycle);
        sender.sendMessage(Component.text("Global:").color(NamedTextColor.YELLOW));
        if (global.isEmpty()) {
            sender.sendMessage(Component.text("  (none)").color(NamedTextColor.GRAY));
        } else {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm");
            for (Map.Entry<String, Long> e : global.entrySet()) {
                sender.sendMessage(Component.text("  " + e.getKey() + " — " + sdf.format(new Date(e.getValue())))
                    .color(NamedTextColor.WHITE));
            }
        }

        // Personal milestones
        if (target != null) {
            Map<String, Long> personal = plugin.getCycleManager().getPlayerMilestones(target, cycle);
            sender.sendMessage(Component.text("Personal:").color(NamedTextColor.YELLOW));
            if (personal.isEmpty()) {
                sender.sendMessage(Component.text("  (none)").color(NamedTextColor.GRAY));
            } else {
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm");
                for (Map.Entry<String, Long> e : personal.entrySet()) {
                    sender.sendMessage(Component.text("  " + e.getKey() + " — " + sdf.format(new Date(e.getValue())))
                        .color(NamedTextColor.WHITE));
                }
            }
        }
        return true;
    }

    private static final int ADV_PAGE_SIZE = 10;

    private boolean handleAdvancements(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can view advancements.");
            return true;
        }

        int cycle = plugin.getCycleManager().getCurrentCycleNumber();
        int page = 1;

        if (args.length >= 2) {
            try { cycle = Integer.parseInt(args[1]); }
            catch (NumberFormatException e) {
                player.sendMessage(Component.text("Usage: /cycle advancements [cycle] [page]").color(NamedTextColor.RED));
                return true;
            }
        }
        if (args.length >= 3) {
            try { page = Math.max(1, Integer.parseInt(args[2])); }
            catch (NumberFormatException ignored) {}
        }

        List<String> advs = plugin.getCycleManager().getArchivedAdvancements(player.getUniqueId(), cycle);
        if (advs.isEmpty()) {
            player.sendMessage(Component.text("No archived advancements for Cycle " + cycle + ".").color(NamedTextColor.YELLOW));
            return true;
        }

        int totalPages = (int) Math.ceil(advs.size() / (double) ADV_PAGE_SIZE);
        page = Math.min(page, totalPages);
        int from = (page - 1) * ADV_PAGE_SIZE;
        int to   = Math.min(from + ADV_PAGE_SIZE, advs.size());

        player.sendMessage(Component.text("=== Cycle " + cycle + " Advancements (page " + page + "/" + totalPages + ") ===")
            .color(NamedTextColor.GOLD));
        for (String key : advs.subList(from, to)) {
            player.sendMessage(Component.text("  " + key).color(NamedTextColor.WHITE));
        }
        if (page < totalPages) {
            player.sendMessage(Component.text("Use /cycle advancements " + cycle + " " + (page + 1) + " for more.")
                .color(NamedTextColor.GRAY));
        }
        return true;
    }

    private boolean handleSetName(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length < 3) {
            sender.sendMessage(Component.text("Usage: /cycle name <cycle> <name...>").color(NamedTextColor.RED));
            return true;
        }
        int cycle;
        try {
            cycle = Integer.parseInt(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Please provide a valid cycle number.").color(NamedTextColor.RED));
            return true;
        }
        String name = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        plugin.getCycleManager().setCycleName(cycle, name);
        sender.sendMessage(Component.text("Cycle " + cycle + " name set to: " + name).color(NamedTextColor.GREEN));
        return true;
    }

    private boolean handleSetLoginMsg(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length < 3) {
            sender.sendMessage(Component.text("Usage: /cycle loginmsg <cycle> <message...>").color(NamedTextColor.RED));
            return true;
        }
        int cycle;
        try {
            cycle = Integer.parseInt(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Please provide a valid cycle number.").color(NamedTextColor.RED));
            return true;
        }
        String msg = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        plugin.getCycleManager().setCycleLoginMessage(cycle, msg);
        sender.sendMessage(Component.text("Cycle " + cycle + " login message set.").color(NamedTextColor.GREEN));
        return true;
    }

    private boolean handleSetCooldown(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length < 2) {
            int current = plugin.getConfig().getInt("tp-cooldown-seconds", 0);
            sender.sendMessage(Component.text("Current tp cooldown: " + current + "s. Usage: /cycle setcooldown <seconds>")
                .color(NamedTextColor.YELLOW));
            return true;
        }
        try {
            int seconds = Integer.parseInt(args[1]);
            if (seconds < 0) throw new NumberFormatException();
            plugin.getConfig().set("tp-cooldown-seconds", seconds);
            plugin.saveConfig();
            lastTpTime.clear();
            sender.sendMessage(Component.text("Tp cooldown set to " + seconds + "s" +
                (seconds == 0 ? " (disabled)." : ".")).color(NamedTextColor.GREEN));
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Please provide a non-negative number of seconds.").color(NamedTextColor.RED));
        }
        return true;
    }

    private boolean handleReload(CommandSender sender) {
        if (!sender.hasPermission("cyclemc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        plugin.reloadConfig();
        // The HTTP endpoint caches port, bind and token from the old config,
        // so it has to be cycled for the reload to mean anything to it.
        plugin.restartApiServer();
        sender.sendMessage(Component.text("config.yml reloaded.").color(NamedTextColor.GREEN));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(Arrays.asList("help", "info", "list", "claim", "tp", "milestones", "advancements"));
            if (sender.hasPermission("cyclemc.admin")) {
                subs.addAll(Arrays.asList("next", "confirm", "exclusive", "name", "loginmsg", "setcooldown", "reload"));
            }
            return subs.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }

        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("claim") && sender instanceof Player player) {
                return plugin.getCycleManager().getClaimableCycles(player.getUniqueId())
                    .stream().map(String::valueOf)
                    .filter(s -> s.startsWith(args[1])).toList();
            }
            if (args[0].equalsIgnoreCase("confirm")) {
                return List.of("cancel").stream()
                    .filter(s -> s.startsWith(args[1])).toList();
            }
            if (args[0].equalsIgnoreCase("next")) {
                return List.of("confirm").stream()
                    .filter(s -> s.startsWith(args[1])).toList();
            }
            if (args[0].equalsIgnoreCase("exclusive")) {
                return List.of("start", "end").stream().filter(s -> s.startsWith(args[1])).toList();
            }
            if (args[0].equalsIgnoreCase("tp")) {
                List<String> options = new ArrayList<>();
                options.add("current");
                plugin.getCycleManager().getAllCycles().keySet()
                    .forEach(n -> options.add(String.valueOf(n)));
                return options.stream().filter(s -> s.startsWith(args[1])).toList();
            }
            if (args[0].equalsIgnoreCase("milestones") || args[0].equalsIgnoreCase("advancements")) {
                return plugin.getCycleManager().getAllCycles().keySet().stream()
                    .map(String::valueOf).filter(s -> s.startsWith(args[1])).toList();
            }
        }

        return List.of();
    }
}
