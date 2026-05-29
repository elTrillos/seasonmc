package com.strillos.seasonsmc;

import com.strillos.seasonsmc.data.PlayerSeasonData;
import com.strillos.seasonsmc.data.SeasonData;
import com.strillos.seasonsmc.util.InventoryUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.generator.structure.Structure;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

public class SeasonManager {

    private final SeasonsPlugin plugin;
    private final Map<Integer, SeasonData> seasons = new LinkedHashMap<>();
    private int currentSeasonNumber = 1;
    private BukkitTask timerTask;

    private boolean exclusivePeriodActive = false;
    private long exclusivePeriodStartTime = 0;

    // true once the auto-timer runs out; stays true until an admin confirms
    private boolean seasonEndPending = false;
    // true if an admin has pre-approved the natural end; fires automatically when timer hits zero
    private boolean seasonPreConfirmed = false;

    private final File seasonsFile;
    private YamlConfiguration seasonsConfig;

    public SeasonManager(SeasonsPlugin plugin) {
        this.plugin = plugin;
        this.seasonsFile = new File(plugin.getDataFolder(), "seasons.yml");
        plugin.getDataFolder().mkdirs();
        if (!seasonsFile.exists()) {
            try {
                seasonsFile.createNewFile();
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not create seasons.yml", e);
            }
        }
        this.seasonsConfig = YamlConfiguration.loadConfiguration(seasonsFile);
    }

    // -------------------------------------------------------------------------
    // Load / Save
    // -------------------------------------------------------------------------

    public void loadData() {
        seasonsConfig = YamlConfiguration.loadConfiguration(seasonsFile);
        currentSeasonNumber = seasonsConfig.getInt("current-season", 1);
        exclusivePeriodActive    = seasonsConfig.getBoolean("exclusive-period-active", false);
        exclusivePeriodStartTime = seasonsConfig.getLong("exclusive-period-start", 0);
        seasonEndPending    = seasonsConfig.getBoolean("season-end-pending", false);
        seasonPreConfirmed  = seasonsConfig.getBoolean("season-pre-confirmed", false);
        seasons.clear();

        ConfigurationSection sec = seasonsConfig.getConfigurationSection("seasons");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                try {
                    int num = Integer.parseInt(key);
                    int sx = sec.getInt(key + ".spawn-x", 0);
                    int sz = sec.getInt(key + ".spawn-z", 0);
                    long st = sec.getLong(key + ".start-time", System.currentTimeMillis());
                    SeasonData sd = new SeasonData(num, st, sx, sz);
                    sd.setName(sec.getString(key + ".name"));
                    sd.setLoginMessage(sec.getString(key + ".login-message"));
                    seasons.put(num, sd);
                } catch (NumberFormatException ignored) {}
            }
        }

        // Bootstrap season 1 if the file was empty
        if (seasons.isEmpty()) {
            World world = getConfiguredWorld();
            int ix = world != null ? (int) world.getSpawnLocation().getX() : 0;
            int iz = world != null ? (int) world.getSpawnLocation().getZ() : 0;
            seasons.put(1, new SeasonData(1, System.currentTimeMillis(), ix, iz));
            currentSeasonNumber = 1;
            saveData();
        }
    }

    public void saveData() {
        seasonsConfig.set("current-season", currentSeasonNumber);
        seasonsConfig.set("exclusive-period-active", exclusivePeriodActive);
        seasonsConfig.set("exclusive-period-start", exclusivePeriodStartTime);
        seasonsConfig.set("season-end-pending", seasonEndPending);
        seasonsConfig.set("season-pre-confirmed", seasonPreConfirmed);
        for (Map.Entry<Integer, SeasonData> e : seasons.entrySet()) {
            String path = "seasons." + e.getKey();
            SeasonData sd = e.getValue();
            seasonsConfig.set(path + ".spawn-x", sd.getSpawnX());
            seasonsConfig.set(path + ".spawn-z", sd.getSpawnZ());
            seasonsConfig.set(path + ".start-time", sd.getStartTimeMillis());
            seasonsConfig.set(path + ".name", sd.getName());
            seasonsConfig.set(path + ".login-message", sd.getLoginMessage());
        }
        try {
            seasonsConfig.save(seasonsFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save seasons.yml", e);
        }
    }

    // -------------------------------------------------------------------------
    // Timer
    // -------------------------------------------------------------------------

    public void startTimerTask() {
        // Run every 5 minutes
        timerTask = new BukkitRunnable() {
            @Override
            public void run() { checkSeasonTimer(); }
        }.runTaskTimer(plugin, 20L * 60, 20L * 60 * 5);
    }

    public void stopTimerTask() {
        if (timerTask != null) {
            timerTask.cancel();
            timerTask = null;
        }
    }

    private void checkSeasonTimer() {
        SeasonData current = getCurrentSeason();
        if (current == null) return;

        // --- State 1: timer elapsed, waiting for admin confirmation ---
        if (seasonEndPending) {
            notifyOpsSeasonPending();
            checkExclusivePeriodTimer();
            return;
        }

        // --- State 2: normal running — day-based countdown warnings ---
        long remaining = getTimeRemainingMillis();
        long intervalMs = 5L * 60 * 1000;
        for (int days : plugin.getConfig().getIntegerList("announce-days-before")) {
            long threshold = (long) days * 24 * 60 * 60 * 1000L;
            if (remaining <= threshold && remaining > threshold - intervalMs) {
                String msg = plugin.getConfig()
                    .getString("season-warning-message", "§e§lSeason {season} ends in {days} day(s)!")
                    .replace("{season}", String.valueOf(currentSeasonNumber))
                    .replace("{days}", String.valueOf(days));
                broadcast(msg);
            }
        }

        if (remaining <= 0) {
            if (seasonPreConfirmed) {
                seasonPreConfirmed = false;
                seasonEndPending = false;
                saveData();
                startNewSeason();
            } else {
                markSeasonEndPending();
            }
            return;
        }

        checkExclusivePeriodTimer();
    }

    /** Called when the auto-timer runs out — parks the season in pending state. */
    private void markSeasonEndPending() {
        seasonEndPending = true;
        saveData();
        SeasonData _psd = getCurrentSeason();
        String _pname = _psd != null ? _psd.getDisplayName() : "Season " + currentSeasonNumber;
        broadcast(sep("SEASON COMPLETE", "§6"));
        broadcast("§6  " + _pname + " §ehas ended.");
        broadcast("§7  An admin will confirm the transition with §e/season confirm <time>§7.");
        notifyOpsSeasonPending();
    }

    /** Sends a direct reminder to all online ops (and console) that confirmation is needed. */
    private void notifyOpsSeasonPending() {
        Component msg = Component.text("[SeasonsMC] Season " + currentSeasonNumber +
            " ended — use /season confirm <time> to schedule the transition.")
            .color(NamedTextColor.GOLD);
        Bukkit.getOnlinePlayers().stream()
            .filter(p -> p.hasPermission("seasonsmc.admin"))
            .forEach(p -> p.sendMessage(msg));
        Bukkit.getConsoleSender().sendMessage(msg);
    }

    /**
     * Called by the /season confirm command.
     * @param delayMs how long from now until the season actually flips
     * @return false if no season end is pending
     */
    public void confirmSeasonEnd() {
        SeasonData sd = getCurrentSeason();
        String name = sd != null ? sd.getDisplayName() : "Season " + currentSeasonNumber;
        if (seasonEndPending) {
            // Timer already expired — fire the transition now
            seasonEndPending = false;
            seasonPreConfirmed = false;
            saveData();
            broadcast(sep("SEASON TRANSITION CONFIRMED", "§c"));
            broadcast("§c  " + name + " §7is ending — transition starting now!");
            startNewSeason();
        } else {
            // Pre-confirm: season still running, will fire when timer hits zero
            seasonPreConfirmed = true;
            saveData();
            long remaining = getTimeRemainingMillis();
            broadcast(sep("SEASON END PRE-CONFIRMED", "§6"));
            broadcast("§e  " + name + " §7will end when its timer expires in §e" + formatDuration(remaining) + "§7.");
        }
    }

    public boolean cancelSeasonEnd() {
        if (!seasonEndPending && !seasonPreConfirmed) return false;
        seasonEndPending = false;
        seasonPreConfirmed = false;
        saveData();
        SeasonData sd = getCurrentSeason();
        String name = sd != null ? sd.getDisplayName() : "Season " + currentSeasonNumber;
        broadcast(sep("TRANSITION CANCELLED", "§a"));
        broadcast("§a  " + name + " §7will continue running.");
        return true;
    }

    public boolean isSeasonEndPending()    { return seasonEndPending; }
    public boolean isSeasonPreConfirmed()  { return seasonPreConfirmed; }

    /** Formats a millisecond duration to a human-readable string like "2h 30m". */
    public static String formatDuration(long ms) {
        long days  = ms / 86_400_000;
        long hours = (ms % 86_400_000) / 3_600_000;
        long mins  = (ms % 3_600_000)  / 60_000;
        long secs  = (ms % 60_000)     / 1_000;
        StringBuilder sb = new StringBuilder();
        if (days  > 0) sb.append(days).append("d ");
        if (hours > 0) sb.append(hours).append("h ");
        if (mins  > 0) sb.append(mins).append("m ");
        if (sb.isEmpty()) sb.append(secs).append("s");
        return sb.toString().trim();
    }

    // -------------------------------------------------------------------------
    // Season Transition
    // -------------------------------------------------------------------------

    public void startNewSeason() {
        stopTimerTask();

        World world = getConfiguredWorld();
        if (world == null) {
            plugin.getLogger().severe("Configured world not found — cannot start new season.");
            startTimerTask();
            return;
        }

        // Archive online players first, then countdown
        int endingSeason = currentSeasonNumber;
        boolean archiveInv = "archive".equals(plugin.getConfig().getString("inventory-mode", "archive"));
        boolean resetAdv = plugin.getConfig().getBoolean("reset-advancements", false);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (archiveInv) {
                archivePlayerInventory(p, endingSeason);
                p.sendMessage(Component.text("Your inventory has been archived for Season " + endingSeason + ". Use /season claim " + endingSeason + " to recover it.")
                    .color(NamedTextColor.GOLD));
            }
            archivePlayerAdvancements(p, endingSeason);
            if (resetAdv) {
                resetPlayerAdvancements(p);
                PlayerSeasonData psd = loadPlayerSeasonData(p.getUniqueId());
                psd.setNeedsAdvancementReset(false);
                savePlayerSeasonData(psd);
            }
        }

        SeasonData _esd = seasons.get(endingSeason);
        String _ename = _esd != null ? _esd.getDisplayName() : "Season " + endingSeason;
        broadcast(sep("SEASON ENDING", "§c"));
        broadcast("§c  " + _ename + " §7ends in §c§l30 seconds§7!");
        broadcast("§7  The new season zone is being prepared...");

        new BukkitRunnable() {
            @Override
            public void run() { executeSeasonTransition(world); }
        }.runTaskLater(plugin, 20L * 30);
    }

    private void executeSeasonTransition(World world) {
        int newSeason = currentSeasonNumber + 1;
        int[] coords  = computeSeasonSpawn(newSeason);
        int newSpawnX = coords[0];
        int newSpawnZ = coords[1];

        String compassName = getCompassName(newSeason);
        String ringLabel   = getRingLabel(newSeason);
        broadcast(sep("PREPARING NEW SEASON", "§6"));
        broadcast("§7  Pre-generating §eSeason " + newSeason + "§7 zone...");
        broadcast("§7  Location: §f" + ringLabel + ", " + compassName + " §8(§f" + newSpawnX + ", " + newSpawnZ + "§8)");

        int radius = plugin.getConfig().getInt("pre-generate-radius-chunks", 16);
        preGenerateChunks(world, newSpawnX, newSpawnZ, radius,
            () -> finalizeSeasonTransition(world, newSeason, newSpawnX, newSpawnZ));
    }

    /**
     * Computes the spawn coordinates for a given season number.
     *
     * Season 1  → original world (0, 0 relative to world spawn)
     * Seasons 2–9  → ring 4 midpoint, 8 compass directions
     * Seasons 10–17 → ring 6 midpoint, same 8 directions
     * Seasons 18–25 → ring 8 midpoint, same 8 directions
     * Beyond season 25 → extrapolated rings at the same angular spacing
     *
     * Compass order (clockwise from North): N, NE, E, SE, S, SW, W, NW
     * Minecraft axes: North = -Z, East = +X
     */
    private int[] computeSeasonSpawn(int seasonNumber) {
        if (seasonNumber <= 1) {
            World w = getConfiguredWorld();
            return new int[]{
                w != null ? (int) w.getSpawnLocation().getX() : 0,
                w != null ? (int) w.getSpawnLocation().getZ() : 0
            };
        }

        List<Integer> ringMidpoints = plugin.getConfig().getIntegerList("ring-midpoints");
        if (ringMidpoints.isEmpty()) {
            ringMidpoints = List.of(11264, 17408, 23552);
        }

        int idx        = seasonNumber - 2; // 0-based index for season 2+
        int ringIdx    = idx / 8;          // which ring pass
        int compassIdx = idx % 8;          // 0=N, 1=NE, 2=E, 3=SE, 4=S, 5=SW, 6=W, 7=NW

        int radius;
        if (ringIdx < ringMidpoints.size()) {
            radius = ringMidpoints.get(ringIdx);
        } else {
            // Extrapolate: keep the same ~6144-block ring spacing as rings 4→6→8
            int lastRadius  = ringMidpoints.get(ringMidpoints.size() - 1);
            int extraPasses = ringIdx - ringMidpoints.size() + 1;
            radius = lastRadius + extraPasses * 6144;
        }

        // angle=0 → North (-Z), increasing clockwise
        double angle = Math.toRadians(compassIdx * 45.0);
        int x = (int) Math.round(radius * Math.sin(angle));   // East component
        int z = (int) Math.round(-radius * Math.cos(angle));  // North component (-Z)

        return new int[]{x, z};
    }

    private static final String[] COMPASS_NAMES = {"North", "Northeast", "East", "Southeast",
                                                    "South", "Southwest", "West", "Northwest"};

    private String getCompassName(int seasonNumber) {
        if (seasonNumber <= 1) return "Origin";
        int compassIdx = (seasonNumber - 2) % 8;
        return COMPASS_NAMES[compassIdx];
    }

    private String getRingLabel(int seasonNumber) {
        if (seasonNumber <= 1) return "Season 1 (origin)";
        List<Integer> rings = plugin.getConfig().getIntegerList("ring-midpoints");
        if (rings.isEmpty()) rings = List.of(11264, 17408, 23552);
        int ringPass = (seasonNumber - 2) / 8;
        if (ringPass < rings.size()) {
            // Map back to approximate Minecraft ring number: 0→4, 1→6, 2→8
            int[] mcRingNumbers = {4, 6, 8};
            int mcRing = ringPass < mcRingNumbers.length ? mcRingNumbers[ringPass] : ringPass * 2 + 4;
            return "Ring " + mcRing + " (~" + rings.get(Math.min(ringPass, rings.size() - 1)) + " blocks)";
        }
        return "Extended ring " + (ringPass + 1);
    }

    private void preGenerateChunks(World world, int centerX, int centerZ, int radiusChunks, Runnable onComplete) {
        int cx = centerX >> 4;
        int cz = centerZ >> 4;

        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                futures.add(world.getChunkAtAsync(cx + dx, cz + dz));
            }
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
            .thenRun(() -> Bukkit.getScheduler().runTask(plugin, onComplete));
    }

    private void finalizeSeasonTransition(World world, int newSeason, int newSpawnX, int newSpawnZ) {
        int safeY = world.getHighestBlockYAt(newSpawnX, newSpawnZ, HeightMap.WORLD_SURFACE) + 1;
        Location newSpawnLoc = new Location(world, newSpawnX + 0.5, safeY, newSpawnZ + 0.5);

        currentSeasonNumber     = newSeason;
        seasonEndPending        = false;
        confirmedTransitionTime = 0;
        SeasonData newSd = new SeasonData(newSeason, System.currentTimeMillis(), newSpawnX, newSpawnZ);
        // Pick up any name / login-message pre-set by an admin before this season started
        newSd.setName(seasonsConfig.getString("seasons." + newSeason + ".name"));
        newSd.setLoginMessage(seasonsConfig.getString("seasons." + newSeason + ".login-message"));
        seasons.put(newSeason, newSd);
        saveData();

        world.setSpawnLocation(newSpawnX, safeY, newSpawnZ);

        // Optional soft world border
        int borderRadius = plugin.getConfig().getInt("border-radius", -1);
        if (borderRadius > 0) {
            WorldBorder border = world.getWorldBorder();
            border.setCenter(newSpawnX, newSpawnZ);
            border.setSize(borderRadius * 2.0);
            border.setDamageAmount(0.0);
            border.setWarningDistance(64);
        }

        // Announce stronghold location if one is found nearby
        int scanRadius = plugin.getConfig().getInt("stronghold-scan-radius", 8000);
        try {
            var result = world.locateNearestStructure(newSpawnLoc, Structure.STRONGHOLD, scanRadius / 16, false);
            if (result != null) {
                Location sh = result.getLocation();
                broadcast("§5  ✦ §5Stronghold located near spawn at §d" +
                    sh.getBlockX() + ", " + sh.getBlockZ() + "§5!");
            }
        } catch (Exception ignored) {}

        // Broadcast season start message
        String startMsg = plugin.getConfig()
            .getString("season-start-message", "§6§lSeason {season} has begun! New world at {x}, {z}!")
            .replace("{season}", newSd.getDisplayName())
            .replace("{x}", String.valueOf(newSpawnX))
            .replace("{z}", String.valueOf(newSpawnZ));
        broadcast(startMsg);

        // Notify online players and update their season data
        for (Player p : Bukkit.getOnlinePlayers()) {
            sendNewSeasonNotification(p, newSeason, newSpawnX, newSpawnZ);
            PlayerSeasonData psd = loadPlayerSeasonData(p.getUniqueId());
            psd.setLastKnownSeason(newSeason);
            psd.setNeedsTeleport(false);
            savePlayerSeasonData(psd);
        }

        // Mark offline players so they get the notification on next login
        markOfflinePlayersForUpdate(newSeason);

        // Start exclusive period if configured
        if (plugin.getConfig().getBoolean("exclusive-period.enabled", true)) {
            startExclusivePeriod();
        }

        // Respawn the Ender Dragon for the new season
        if (plugin.getConfig().getBoolean("reset-dragon-on-new-season", true)) {
            resetEnderDragon();
        }

        startTimerTask();
        plugin.getLogger().info("Season " + newSeason + " started at X=" + newSpawnX + " Z=" + newSpawnZ);
    }

    // -------------------------------------------------------------------------
    // Exclusive Period
    // -------------------------------------------------------------------------

    public void startExclusivePeriod() {
        exclusivePeriodActive = true;
        exclusivePeriodStartTime = System.currentTimeMillis();
        saveData();
        broadcast(sep("EXCLUSIVE PERIOD", "§5"));
        broadcast("§d  Access is restricted — the season is not yet fully open.");
        broadcast("§7  Slay the §5Ender Dragon §7to unlock §eclaims §7and §epast-season travel§7.");
    }

    public void endExclusivePeriod() {
        if (!exclusivePeriodActive) return;
        exclusivePeriodActive = false;
        saveData();
        broadcast(sep("ACCESS UNLOCKED", "§a"));
        broadcast("§a  The Ender Dragon has fallen — the season is now fully open!");
        broadcast("§a  Use §e/season claim §ato recover your past-season inventory.");
    }

    public boolean isExclusivePeriodActive() {
        return exclusivePeriodActive;
    }

    private void checkExclusivePeriodTimer() {
        if (!exclusivePeriodActive) return;
        int durationDays = plugin.getConfig().getInt("exclusive-period.duration-days", 7);
        if (durationDays < 0) return; // -1 = dragon-kill only, no timer
        long durationMs = (long) durationDays * 24 * 60 * 60 * 1000L;
        if (System.currentTimeMillis() - exclusivePeriodStartTime >= durationMs) {
            endExclusivePeriod();
        }
    }

    // -------------------------------------------------------------------------
    // Ender Dragon Reset
    // -------------------------------------------------------------------------

    public void resetEnderDragon() {
        String endWorldName = plugin.getConfig().getString("end-world-name", "world_the_end");
        World endWorld = Bukkit.getWorld(endWorldName);
        if (endWorld == null) {
            plugin.getLogger().warning("End world '" + endWorldName + "' not found — dragon not reset.");
            return;
        }
        try {
            var battle = endWorld.getEnderDragonBattle();
            if (battle != null) {
                battle.initiateRespawn();
                plugin.getLogger().info("Ender Dragon respawn initiated for Season " + currentSeasonNumber + ".");
                broadcast("§5  ◆ §5The cycle begins again, the §dEnder Dragon §5emerges once more§7...");
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Could not reset Ender Dragon: " + e.getMessage());
        }
    }

    private void sendNewSeasonNotification(Player player, int season, int spawnX, int spawnZ) {
        SeasonData sd = seasons.get(season);
        String displayName = sd != null ? sd.getDisplayName() : "Season " + season;
        player.sendMessage(Component.text(displayName + " has started! ")
            .color(NamedTextColor.GOLD)
            .append(Component.text("[Teleport to new spawn]")
                .color(NamedTextColor.GREEN)
                .clickEvent(ClickEvent.runCommand("/season tp current"))
                .hoverEvent(HoverEvent.showText(
                    Component.text("Go to " + displayName + " spawn: " + spawnX + ", " + spawnZ)))));
    }

    private void markOfflinePlayersForUpdate(int newSeason) {
        File dir = new File(plugin.getDataFolder(), "playerdata");
        if (!dir.exists()) return;

        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return;

        for (File file : files) {
            String uuidStr = file.getName().replace(".yml", "");
            try {
                UUID uuid = UUID.fromString(uuidStr);
                if (Bukkit.getPlayer(uuid) != null) continue; // already handled online
                YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
                if (cfg.getInt("last-known-season", 1) < newSeason) {
                    cfg.set("needs-teleport", true);
                    if (plugin.getConfig().getBoolean("reset-advancements", false)) {
                        cfg.set("needs-advancement-reset", true);
                    }
                    try { cfg.save(file); } catch (IOException ignored) {}
                }
            } catch (IllegalArgumentException ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // Inventory Archiving
    // -------------------------------------------------------------------------

    public void archivePlayerInventory(Player player, int season) {
        File dir = new File(plugin.getDataFolder(), "inventories/season_" + season);
        dir.mkdirs();
        File file = new File(dir, player.getUniqueId() + ".yml");

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("archived-at", System.currentTimeMillis());
        cfg.set("season", season);
        cfg.set("player-name", player.getName());

        // getStorageContents() returns only the 36 main slots (hotbar + main),
        // deliberately excluding armor and offhand to avoid double-archiving.
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            String s = InventoryUtil.serialize(contents[i]);
            if (s != null) cfg.set("inventory." + i, s);
        }

        String[] armorNames = {"FEET", "LEGS", "CHEST", "HEAD"};
        ItemStack[] armor = player.getInventory().getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            String s = InventoryUtil.serialize(armor[i]);
            if (s != null) cfg.set("armor." + armorNames[i], s);
        }

        String offHand = InventoryUtil.serialize(player.getInventory().getItemInOffHand());
        if (offHand != null) cfg.set("off-hand", offHand);

        ItemStack[] ender = player.getEnderChest().getContents();
        for (int i = 0; i < ender.length; i++) {
            String s = InventoryUtil.serialize(ender[i]);
            if (s != null) cfg.set("ender-chest." + i, s);
        }

        try {
            cfg.save(file);
            player.getInventory().clear();
            player.getInventory().setArmorContents(new ItemStack[4]);
            player.getInventory().setItemInOffHand(null);
            player.getEnderChest().clear();
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not archive inventory for " + player.getName(), e);
        }
    }

    public boolean claimSeasonInventory(Player player, int season) {
        File file = new File(plugin.getDataFolder(),
            "inventories/season_" + season + "/" + player.getUniqueId() + ".yml");
        if (!file.exists()) return false;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);

        ConfigurationSection invSec = cfg.getConfigurationSection("inventory");
        if (invSec != null) {
            for (String key : invSec.getKeys(false)) {
                ItemStack item = InventoryUtil.deserialize(invSec.getString(key));
                if (item != null) addOrDrop(player, item);
            }
        }

        ConfigurationSection armorSec = cfg.getConfigurationSection("armor");
        if (armorSec != null) {
            for (String slot : List.of("HEAD", "CHEST", "LEGS", "FEET")) {
                ItemStack item = InventoryUtil.deserialize(armorSec.getString(slot));
                if (item != null) addOrDrop(player, item);
            }
        }

        ItemStack offHand = InventoryUtil.deserialize(cfg.getString("off-hand"));
        if (offHand != null) addOrDrop(player, offHand);

        ConfigurationSection enderSec = cfg.getConfigurationSection("ender-chest");
        if (enderSec != null) {
            for (String key : enderSec.getKeys(false)) {
                try {
                    int slot = Integer.parseInt(key);
                    ItemStack item = InventoryUtil.deserialize(enderSec.getString(key));
                    if (item != null) {
                        ItemStack existing = player.getEnderChest().getItem(slot);
                        if (existing == null || existing.getType().isAir()) {
                            player.getEnderChest().setItem(slot, item);
                        } else {
                            addOrDrop(player, item);
                        }
                    }
                } catch (NumberFormatException ignored) {}
            }
        }

        file.delete();
        return true;
    }

    public List<Integer> getClaimableSeasons(UUID playerUuid) {
        List<Integer> result = new ArrayList<>();
        File invDir = new File(plugin.getDataFolder(), "inventories");
        if (!invDir.exists()) return result;

        File[] dirs = invDir.listFiles(File::isDirectory);
        if (dirs == null) return result;

        for (File dir : dirs) {
            if (!dir.getName().startsWith("season_")) continue;
            if (!new File(dir, playerUuid + ".yml").exists()) continue;
            try {
                result.add(Integer.parseInt(dir.getName().substring(7)));
            } catch (NumberFormatException ignored) {}
        }
        Collections.sort(result);
        return result;
    }

    private void addOrDrop(Player player, ItemStack item) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
        for (ItemStack drop : overflow.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), drop);
        }
    }

    // -------------------------------------------------------------------------
    // Player Data
    // -------------------------------------------------------------------------

    public PlayerSeasonData loadPlayerSeasonData(UUID uuid) {
        File dir = new File(plugin.getDataFolder(), "playerdata");
        dir.mkdirs();
        File file = new File(dir, uuid + ".yml");
        if (!file.exists()) return new PlayerSeasonData(uuid, currentSeasonNumber, false, false);

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        return new PlayerSeasonData(uuid,
            cfg.getInt("last-known-season", currentSeasonNumber),
            cfg.getBoolean("needs-teleport", false),
            cfg.getBoolean("needs-advancement-reset", false));
    }

    public void savePlayerSeasonData(PlayerSeasonData data) {
        File dir = new File(plugin.getDataFolder(), "playerdata");
        dir.mkdirs();
        File file = new File(dir, data.getPlayerUuid() + ".yml");

        YamlConfiguration cfg = loadOrCreatePlayerConfig(file);
        cfg.set("last-known-season", data.getLastKnownSeason());
        cfg.set("needs-teleport", data.isNeedsTeleport());
        cfg.set("needs-advancement-reset", data.isNeedsAdvancementReset());
        try {
            cfg.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save player data for " + data.getPlayerUuid());
        }
    }

    // -------------------------------------------------------------------------
    // Player Events (called from listener)
    // -------------------------------------------------------------------------

    public void onPlayerJoin(Player player) {
        PlayerSeasonData psd = loadPlayerSeasonData(player.getUniqueId());
        boolean missedSeason = psd.isNeedsTeleport() || psd.getLastKnownSeason() < currentSeasonNumber;
        SeasonData sd = getCurrentSeason();

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;

            if (sd != null && missedSeason || psd.isNeedsAdvancementReset()) {
                if (psd.isNeedsAdvancementReset()) {
                    archivePlayerAdvancements(player, psd.getLastKnownSeason());
                    resetPlayerAdvancements(player);
                    psd.setNeedsAdvancementReset(false);
                }
                if (missedSeason && sd != null) {
                    String displayName = sd.getDisplayName();
                    player.sendMessage(Component.text(displayName + " started while you were away! ")
                        .color(NamedTextColor.GOLD)
                        .append(Component.text("[Teleport to spawn]")
                            .color(NamedTextColor.GREEN)
                            .clickEvent(ClickEvent.runCommand("/season tp current"))
                            .hoverEvent(HoverEvent.showText(
                                Component.text(displayName + " spawn: " + sd.getSpawnX() + ", " + sd.getSpawnZ())))));
                }
                psd.setNeedsTeleport(false);
                psd.setLastKnownSeason(currentSeasonNumber);
                savePlayerSeasonData(psd);
            }

            // Show the current season's login message on every join
            if (sd != null && sd.getLoginMessage() != null) {
                player.sendMessage(LegacyComponentSerializer.legacySection().deserialize(sd.getLoginMessage()));
            }
        }, 20L);
    }

    public void onPlayerQuit(Player player) {
        PlayerSeasonData psd = loadPlayerSeasonData(player.getUniqueId());
        psd.setLastKnownSeason(currentSeasonNumber);
        savePlayerSeasonData(psd);
    }

    // -------------------------------------------------------------------------
    // Milestones
    // -------------------------------------------------------------------------

    public void recordPlayerMilestone(UUID uuid, String milestone) {
        File file = playerDataFile(uuid);
        YamlConfiguration cfg = loadOrCreatePlayerConfig(file);
        String path = "milestones." + currentSeasonNumber + "." + milestone;
        if (!cfg.contains(path)) {
            cfg.set(path, System.currentTimeMillis());
            try { cfg.save(file); } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to save milestone for " + uuid, e);
            }
        }
    }

    public boolean hasPlayerMilestone(UUID uuid, int season, String milestone) {
        File file = playerDataFile(uuid);
        if (!file.exists()) return false;
        return YamlConfiguration.loadConfiguration(file).contains("milestones." + season + "." + milestone);
    }

    public Map<String, Long> getPlayerMilestones(UUID uuid, int season) {
        File file = playerDataFile(uuid);
        if (!file.exists()) return Map.of();
        ConfigurationSection sec = YamlConfiguration.loadConfiguration(file)
            .getConfigurationSection("milestones." + season);
        if (sec == null) return Map.of();
        Map<String, Long> result = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            result.put(key, sec.getLong(key));
        }
        return result;
    }

    public void recordGlobalMilestone(String milestone) {
        File file = new File(plugin.getDataFolder(), "seasons.yml");
        YamlConfiguration cfg = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        String path = "seasons." + currentSeasonNumber + ".milestones." + milestone;
        if (!cfg.contains(path)) {
            cfg.set(path, System.currentTimeMillis());
            try { cfg.save(file); } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to save global milestone", e);
            }
        }
    }

    public Map<String, Long> getGlobalMilestones(int season) {
        File file = new File(plugin.getDataFolder(), "seasons.yml");
        if (!file.exists()) return Map.of();
        ConfigurationSection sec = YamlConfiguration.loadConfiguration(file)
            .getConfigurationSection("seasons." + season + ".milestones");
        if (sec == null) return Map.of();
        Map<String, Long> result = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            result.put(key, sec.getLong(key));
        }
        return result;
    }

    // -------------------------------------------------------------------------
    // Advancements
    // -------------------------------------------------------------------------

    public void archivePlayerAdvancements(Player player, int season) {
        File file = playerDataFile(player.getUniqueId());
        YamlConfiguration cfg = loadOrCreatePlayerConfig(file);
        List<String> earned = new ArrayList<>();
        Iterator<Advancement> it = Bukkit.advancementIterator();
        while (it.hasNext()) {
            Advancement adv = it.next();
            if (adv.getKey().getKey().startsWith("recipes/")) continue;
            AdvancementProgress prog = player.getAdvancementProgress(adv);
            if (prog.isDone()) {
                earned.add(adv.getKey().toString());
            }
        }
        cfg.set("advancements." + season, earned);
        try { cfg.save(file); } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to archive advancements for " + player.getUniqueId(), e);
        }
    }

    public void resetPlayerAdvancements(Player player) {
        Iterator<Advancement> it = Bukkit.advancementIterator();
        while (it.hasNext()) {
            Advancement adv = it.next();
            if (adv.getKey().getKey().startsWith("recipes/")) continue;
            AdvancementProgress prog = player.getAdvancementProgress(adv);
            for (String criterion : prog.getAwardedCriteria()) {
                prog.revokeCriteria(criterion);
            }
        }
    }

    @SuppressWarnings("unchecked")
    public List<String> getArchivedAdvancements(UUID uuid, int season) {
        File file = playerDataFile(uuid);
        if (!file.exists()) return List.of();
        Object raw = YamlConfiguration.loadConfiguration(file).get("advancements." + season);
        if (raw instanceof List<?> list) {
            return (List<String>) list;
        }
        return List.of();
    }

    // -------------------------------------------------------------------------
    // Season Metadata (name / login message)
    // -------------------------------------------------------------------------

    public void setSeasonName(int season, String name) {
        SeasonData sd = seasons.get(season);
        if (sd != null) sd.setName(name);
        // Always persist so pre-set names survive before the season starts
        seasonsConfig.set("seasons." + season + ".name", (name != null && !name.isBlank()) ? name : null);
        try { seasonsConfig.save(seasonsFile); } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to save season name", e);
        }
    }

    public void setSeasonLoginMessage(int season, String msg) {
        SeasonData sd = seasons.get(season);
        if (sd != null) sd.setLoginMessage(msg);
        seasonsConfig.set("seasons." + season + ".login-message", (msg != null && !msg.isBlank()) ? msg : null);
        try { seasonsConfig.save(seasonsFile); } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to save season login message", e);
        }
    }

    // -------------------------------------------------------------------------
    // Accessors
    // -------------------------------------------------------------------------

    public World getConfiguredWorld() {
        return Bukkit.getWorld(plugin.getConfig().getString("world-name", "world"));
    }

    public SeasonData getCurrentSeason() { return seasons.get(currentSeasonNumber); }

    public int getCurrentSeasonNumber() { return currentSeasonNumber; }

    public SeasonData getSeasonData(int season) { return seasons.get(season); }

    public Map<Integer, SeasonData> getAllSeasons() { return Collections.unmodifiableMap(seasons); }

    public long getSeasonDurationMillis() {
        return (long) plugin.getConfig().getInt("season-duration-days", 60) * 24 * 60 * 60 * 1000L;
    }

    public long getTimeRemainingMillis() {
        SeasonData sd = getCurrentSeason();
        if (sd == null) return 0;
        return Math.max(0, sd.getStartTimeMillis() + getSeasonDurationMillis() - System.currentTimeMillis());
    }

    private YamlConfiguration loadOrCreatePlayerConfig(File file) {
        return file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
    }

    private File playerDataFile(UUID uuid) {
        File dir = new File(plugin.getDataFolder(), "playerdata");
        dir.mkdirs();
        return new File(dir, uuid + ".yml");
    }

    private static void broadcast(String legacyMessage) {
        Bukkit.broadcast(LegacyComponentSerializer.legacySection().deserialize(legacyMessage));
    }

    /** Titled separator line: §8§m──── §COLOR§l TITLE §r§8§m──── */
    private static String sep(String title, String colorCode) {
        return "§8§m            §r " + colorCode + "§l " + title + " §r§8§m            §r";
    }

    public Location getSeasonSpawnLocation(int seasonNumber) {
        SeasonData sd = seasons.get(seasonNumber);
        if (sd == null) return null;
        World world = getConfiguredWorld();
        if (world == null) return null;
        int y = world.getHighestBlockYAt(sd.getSpawnX(), sd.getSpawnZ(), HeightMap.WORLD_SURFACE) + 1;
        return new Location(world, sd.getSpawnX() + 0.5, y, sd.getSpawnZ() + 0.5);
    }
}
