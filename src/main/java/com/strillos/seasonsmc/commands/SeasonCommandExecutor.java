package com.strillos.seasonsmc.commands;

import com.strillos.seasonsmc.SeasonsPlugin;
import com.strillos.seasonsmc.data.SeasonData;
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

public class SeasonCommandExecutor implements CommandExecutor, TabCompleter {

    private final SeasonsPlugin plugin;
    private final Map<UUID, Long> lastTpTime = new HashMap<>();
    private final Map<UUID, Long> pendingNextConfirm = new HashMap<>();
    private static final long NEXT_CONFIRM_WINDOW_MS = 30_000;

    public SeasonCommandExecutor(SeasonsPlugin plugin) {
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
                sender.sendMessage(Component.text("Unknown subcommand. Type /season help for a list of commands.")
                    .color(NamedTextColor.RED));
                yield true;
            }
        };
    }

    private boolean handleHelp(CommandSender sender) {
        boolean isAdmin = sender.hasPermission("seasonsmc.admin");
        sender.sendMessage(Component.text("=== SeasonsMC Help ===").color(NamedTextColor.GOLD));
        sender.sendMessage(helpLine("/season info",              "Show current season, spawn, and time remaining."));
        sender.sendMessage(helpLine("/season list",              "List all seasons with dates and spawn coords."));
        sender.sendMessage(helpLine("/season tp [season]",       "Teleport to a season's spawn. Defaults to current."));
        sender.sendMessage(helpLine("/season claim [season]",    "Reclaim your archived inventory from a past season."));
        sender.sendMessage(helpLine("/season milestones [season]","Show global and personal milestones for a season."));
        sender.sendMessage(helpLine("/season advancements [season] [page]", "List your archived advancements for a season."));
        if (isAdmin) {
            sender.sendMessage(Component.text("-- Admin --").color(NamedTextColor.DARK_GRAY));
            sender.sendMessage(helpLine("/season next [confirm]",        "Skip the current season immediately (requires confirmation)."));
            sender.sendMessage(helpLine("/season confirm [cancel]",      "Pre-approve the natural season end, or cancel it."));
            sender.sendMessage(helpLine("/season exclusive [start|end]", "Check or force-toggle the exclusive period."));
            sender.sendMessage(helpLine("/season name <season> <name>",    "Set a display name for a season."));
            sender.sendMessage(helpLine("/season loginmsg <season> <msg>", "Set the login message shown each time players join."));
            sender.sendMessage(helpLine("/season setcooldown <seconds>",   "Set the /season tp cooldown (0 to disable)."));
            sender.sendMessage(helpLine("/season reload",                  "Reload config.yml."));
        }
        return true;
    }

    private static Component helpLine(String usage, String description) {
        return Component.text(usage).color(NamedTextColor.YELLOW)
            .append(Component.text(" — " + description).color(NamedTextColor.GRAY));
    }

    private boolean handleInfo(CommandSender sender) {
        int current = plugin.getSeasonManager().getCurrentSeasonNumber();
        SeasonData sd = plugin.getSeasonManager().getCurrentSeason();
        long remaining = plugin.getSeasonManager().getTimeRemainingMillis();

        long days  = TimeUnit.MILLISECONDS.toDays(remaining);
        long hours = TimeUnit.MILLISECONDS.toHours(remaining) % 24;

        String displayName = sd != null ? sd.getDisplayName() : "Season " + current;
        sender.sendMessage(Component.text("=== SeasonsMC ===").color(NamedTextColor.GOLD));
        sender.sendMessage(Component.text("Season: ").color(NamedTextColor.YELLOW)
            .append(Component.text(displayName).color(NamedTextColor.WHITE)));
        if (sd != null) {
            sender.sendMessage(Component.text("Spawn:  ").color(NamedTextColor.YELLOW)
                .append(Component.text(sd.getSpawnX() + ", " + sd.getSpawnZ()).color(NamedTextColor.WHITE)));
        }
        if (plugin.getSeasonManager().isSeasonEndPending()) {
            sender.sendMessage(Component.text("Status: ").color(NamedTextColor.YELLOW)
                .append(Component.text("Waiting for admin confirmation (/season confirm)")
                    .color(NamedTextColor.GOLD)));
        } else {
            sender.sendMessage(Component.text("Ends in: ").color(NamedTextColor.YELLOW)
                .append(Component.text(days + "d " + hours + "h").color(NamedTextColor.WHITE))
                .append(plugin.getSeasonManager().isSeasonPreConfirmed()
                    ? Component.text("  (end confirmed)").color(NamedTextColor.GREEN)
                    : Component.empty()));
        }
        return true;
    }

    private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("yyyy-MM-dd");

    private boolean handleList(CommandSender sender) {
        Map<Integer, SeasonData> all = plugin.getSeasonManager().getAllSeasons();
        int current = plugin.getSeasonManager().getCurrentSeasonNumber();
        long durationMs = plugin.getSeasonManager().getSeasonDurationMillis();

        sender.sendMessage(Component.text("=== All Seasons ===").color(NamedTextColor.GOLD));
        for (Map.Entry<Integer, SeasonData> e : all.entrySet()) {
            SeasonData sd = e.getValue();
            boolean isCurrent = e.getKey() == current;

            String start = DATE_FMT.format(new Date(sd.getStartTimeMillis()));

            SeasonData next = all.get(e.getKey() + 1);
            String end = next != null
                ? DATE_FMT.format(new Date(next.getStartTimeMillis()))
                : isCurrent ? DATE_FMT.format(new Date(sd.getStartTimeMillis() + durationMs)) : "?";

            String label = sd.getDisplayName()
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

        if (plugin.getSeasonManager().isExclusivePeriodActive()) {
            player.sendMessage(Component.text("The exclusive period is active! Claims unlock once the Ender Dragon is slain.")
                .color(NamedTextColor.RED));
            return true;
        }

        if (args.length < 2) {
            List<Integer> claimable = plugin.getSeasonManager().getClaimableSeasons(player.getUniqueId());
            if (claimable.isEmpty()) {
                player.sendMessage(Component.text("You have no archived inventories to claim.").color(NamedTextColor.YELLOW));
            } else {
                player.sendMessage(Component.text("Claimable seasons: " + claimable).color(NamedTextColor.YELLOW));
                player.sendMessage(Component.text("Use /season claim <number>").color(NamedTextColor.GRAY));
            }
            return true;
        }

        try {
            int season = Integer.parseInt(args[1]);
            if (season == plugin.getSeasonManager().getCurrentSeasonNumber()) {
                player.sendMessage(Component.text("You cannot claim from the current season.").color(NamedTextColor.RED));
                return true;
            }
            boolean ok = plugin.getSeasonManager().claimSeasonInventory(player, season);
            if (ok) {
                player.sendMessage(Component.text("Season " + season + " inventory restored! Overflow dropped at your feet.")
                    .color(NamedTextColor.GREEN));
            } else {
                player.sendMessage(Component.text("No archived inventory found for Season " + season + ".")
                    .color(NamedTextColor.RED));
            }
        } catch (NumberFormatException e) {
            player.sendMessage(Component.text("Please provide a valid season number.").color(NamedTextColor.RED));
        }
        return true;
    }

    private boolean handleTp(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can teleport.");
            return true;
        }

        int targetSeason;
        if (args.length < 2 || args[1].equalsIgnoreCase("current")) {
            targetSeason = plugin.getSeasonManager().getCurrentSeasonNumber();
        } else {
            try {
                targetSeason = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                player.sendMessage(Component.text("Please provide a valid season number or 'current'.").color(NamedTextColor.RED));
                return true;
            }
        }

        if (targetSeason != plugin.getSeasonManager().getCurrentSeasonNumber()
                && plugin.getSeasonManager().isExclusivePeriodActive()) {
            player.sendMessage(Component.text("The exclusive period is active! Past-season teleports unlock once the Ender Dragon is slain.")
                .color(NamedTextColor.RED));
            return true;
        }

        // Cooldown check — admins bypass it
        if (!player.hasPermission("seasonsmc.admin")) {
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

        Location loc = plugin.getSeasonManager().getSeasonSpawnLocation(targetSeason);
        if (loc == null) {
            player.sendMessage(Component.text("Season " + targetSeason + " not found.").color(NamedTextColor.RED));
            return true;
        }

        player.teleport(loc);
        player.sendMessage(Component.text("Teleported to Season " + targetSeason + " spawn.").color(NamedTextColor.GREEN));
        return true;
    }

    private static String formatCooldown(long ms) {
        long secs = ms / 1000;
        long m = secs / 60;
        long s = secs % 60;
        return m > 0 ? m + "m " + s + "s" : s + "s";
    }

    private boolean handleNext(CommandSender sender, String[] args) {
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }

        UUID key = sender instanceof Player p ? p.getUniqueId() : new UUID(0, 0);
        boolean isConfirm = args.length >= 2 && args[1].equalsIgnoreCase("confirm");

        Long pendingAt = pendingNextConfirm.get(key);
        boolean hasPending = pendingAt != null && System.currentTimeMillis() - pendingAt < NEXT_CONFIRM_WINDOW_MS;

        if (isConfirm) {
            if (!hasPending) {
                sender.sendMessage(Component.text("No pending /season next to confirm, or it timed out. Run /season next first.")
                    .color(NamedTextColor.RED));
                return true;
            }
            pendingNextConfirm.remove(key);
            sender.sendMessage(Component.text("Confirmed — initiating season transition now.").color(NamedTextColor.GOLD));
            plugin.getSeasonManager().startNewSeason();
            return true;
        }

        int current = plugin.getSeasonManager().getCurrentSeasonNumber();
        pendingNextConfirm.put(key, System.currentTimeMillis());
        sender.sendMessage(Component.text("⚠ This will force-end Season " + current + " for all players.")
            .color(NamedTextColor.RED));
        sender.sendMessage(Component.text("Run /season next confirm within 30s to proceed.")
            .color(NamedTextColor.YELLOW));
        return true;
    }

    private boolean handleConfirm(CommandSender sender, String[] args) {
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("cancel")) {
            boolean cancelled = plugin.getSeasonManager().cancelSeasonEnd();
            if (cancelled) {
                sender.sendMessage(Component.text("Season transition cancelled. The season will continue running.")
                    .color(NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("There is no pending or pre-confirmed transition to cancel.")
                    .color(NamedTextColor.YELLOW));
            }
            return true;
        }
        plugin.getSeasonManager().confirmSeasonEnd();
        return true;
    }


    private boolean handleExclusive(CommandSender sender, String[] args) {
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }

        boolean active = plugin.getSeasonManager().isExclusivePeriodActive();

        if (args.length < 2) {
            sender.sendMessage(Component.text("Exclusive period: " + (active ? "ACTIVE" : "INACTIVE"))
                .color(active ? NamedTextColor.RED : NamedTextColor.GREEN));
            if (active) {
                sender.sendMessage(Component.text("Use /season exclusive end to force-end it.").color(NamedTextColor.GRAY));
            } else {
                sender.sendMessage(Component.text("Use /season exclusive start to force-start it.").color(NamedTextColor.GRAY));
            }
            return true;
        }

        switch (args[1].toLowerCase()) {
            case "end" -> {
                if (!active) {
                    sender.sendMessage(Component.text("No exclusive period is currently active.").color(NamedTextColor.YELLOW));
                } else {
                    plugin.getSeasonManager().endExclusivePeriod();
                    sender.sendMessage(Component.text("Exclusive period force-ended.").color(NamedTextColor.GREEN));
                }
            }
            case "start" -> {
                plugin.getSeasonManager().startExclusivePeriod();
                sender.sendMessage(Component.text("Exclusive period force-started.").color(NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text("Usage: /season exclusive [start|end]").color(NamedTextColor.RED));
        }
        return true;
    }

    private boolean handleMilestones(CommandSender sender, String[] args) {
        int season;
        UUID target;

        if (sender instanceof Player player && args.length < 2) {
            season = plugin.getSeasonManager().getCurrentSeasonNumber();
            target = player.getUniqueId();
        } else if (args.length >= 2) {
            try {
                season = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Usage: /season milestones [season]").color(NamedTextColor.RED));
                return true;
            }
            target = sender instanceof Player p ? p.getUniqueId() : null;
        } else {
            sender.sendMessage(Component.text("Usage: /season milestones [season]").color(NamedTextColor.RED));
            return true;
        }

        sender.sendMessage(Component.text("=== Season " + season + " Milestones ===").color(NamedTextColor.GOLD));

        // Global milestones
        Map<String, Long> global = plugin.getSeasonManager().getGlobalMilestones(season);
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
            Map<String, Long> personal = plugin.getSeasonManager().getPlayerMilestones(target, season);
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

        int season = plugin.getSeasonManager().getCurrentSeasonNumber();
        int page = 1;

        if (args.length >= 2) {
            try { season = Integer.parseInt(args[1]); }
            catch (NumberFormatException e) {
                player.sendMessage(Component.text("Usage: /season advancements [season] [page]").color(NamedTextColor.RED));
                return true;
            }
        }
        if (args.length >= 3) {
            try { page = Math.max(1, Integer.parseInt(args[2])); }
            catch (NumberFormatException ignored) {}
        }

        List<String> advs = plugin.getSeasonManager().getArchivedAdvancements(player.getUniqueId(), season);
        if (advs.isEmpty()) {
            player.sendMessage(Component.text("No archived advancements for Season " + season + ".").color(NamedTextColor.YELLOW));
            return true;
        }

        int totalPages = (int) Math.ceil(advs.size() / (double) ADV_PAGE_SIZE);
        page = Math.min(page, totalPages);
        int from = (page - 1) * ADV_PAGE_SIZE;
        int to   = Math.min(from + ADV_PAGE_SIZE, advs.size());

        player.sendMessage(Component.text("=== Season " + season + " Advancements (page " + page + "/" + totalPages + ") ===")
            .color(NamedTextColor.GOLD));
        for (String key : advs.subList(from, to)) {
            player.sendMessage(Component.text("  " + key).color(NamedTextColor.WHITE));
        }
        if (page < totalPages) {
            player.sendMessage(Component.text("Use /season advancements " + season + " " + (page + 1) + " for more.")
                .color(NamedTextColor.GRAY));
        }
        return true;
    }

    private boolean handleSetName(CommandSender sender, String[] args) {
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length < 3) {
            sender.sendMessage(Component.text("Usage: /season name <season> <name...>").color(NamedTextColor.RED));
            return true;
        }
        int season;
        try {
            season = Integer.parseInt(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Please provide a valid season number.").color(NamedTextColor.RED));
            return true;
        }
        String name = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        plugin.getSeasonManager().setSeasonName(season, name);
        sender.sendMessage(Component.text("Season " + season + " name set to: " + name).color(NamedTextColor.GREEN));
        return true;
    }

    private boolean handleSetLoginMsg(CommandSender sender, String[] args) {
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length < 3) {
            sender.sendMessage(Component.text("Usage: /season loginmsg <season> <message...>").color(NamedTextColor.RED));
            return true;
        }
        int season;
        try {
            season = Integer.parseInt(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Please provide a valid season number.").color(NamedTextColor.RED));
            return true;
        }
        String msg = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        plugin.getSeasonManager().setSeasonLoginMessage(season, msg);
        sender.sendMessage(Component.text("Season " + season + " login message set.").color(NamedTextColor.GREEN));
        return true;
    }

    private boolean handleSetCooldown(CommandSender sender, String[] args) {
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        if (args.length < 2) {
            int current = plugin.getConfig().getInt("tp-cooldown-seconds", 0);
            sender.sendMessage(Component.text("Current tp cooldown: " + current + "s. Usage: /season setcooldown <seconds>")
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
        if (!sender.hasPermission("seasonsmc.admin")) {
            sender.sendMessage(Component.text("You don't have permission for that.").color(NamedTextColor.RED));
            return true;
        }
        plugin.reloadConfig();
        sender.sendMessage(Component.text("config.yml reloaded.").color(NamedTextColor.GREEN));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(Arrays.asList("help", "info", "list", "claim", "tp", "milestones", "advancements"));
            if (sender.hasPermission("seasonsmc.admin")) {
                subs.addAll(Arrays.asList("next", "confirm", "exclusive", "name", "loginmsg", "setcooldown", "reload"));
            }
            return subs.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }

        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("claim") && sender instanceof Player player) {
                return plugin.getSeasonManager().getClaimableSeasons(player.getUniqueId())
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
                plugin.getSeasonManager().getAllSeasons().keySet()
                    .forEach(n -> options.add(String.valueOf(n)));
                return options.stream().filter(s -> s.startsWith(args[1])).toList();
            }
            if (args[0].equalsIgnoreCase("milestones") || args[0].equalsIgnoreCase("advancements")) {
                return plugin.getSeasonManager().getAllSeasons().keySet().stream()
                    .map(String::valueOf).filter(s -> s.startsWith(args[1])).toList();
            }
        }

        return List.of();
    }
}
