package com.strillos.cyclemc;

import com.strillos.cyclemc.data.PlayerCycleData;
import com.strillos.cyclemc.data.CycleData;
import com.strillos.cyclemc.util.InventoryUtil;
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

public class CycleManager {

    private final CyclePlugin plugin;
    private final Map<Integer, CycleData> cycles = new LinkedHashMap<>();
    private int currentCycleNumber = 1;
    private BukkitTask timerTask;

    private boolean exclusivePeriodActive = false;
    private long exclusivePeriodStartTime = 0;

    // true once the auto-timer runs out; stays true until an admin confirms
    private boolean cycleEndPending = false;
    // true if an admin has pre-approved the natural end; fires automatically when timer hits zero
    private boolean cyclePreConfirmed = false;

    private final File cyclesFile;
    private YamlConfiguration cyclesConfig;

    public CycleManager(CyclePlugin plugin) {
        this.plugin = plugin;
        this.cyclesFile = new File(plugin.getDataFolder(), "cycles.yml");
        plugin.getDataFolder().mkdirs();
        if (!cyclesFile.exists()) {
            try {
                cyclesFile.createNewFile();
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not create cycles.yml", e);
            }
        }
        this.cyclesConfig = YamlConfiguration.loadConfiguration(cyclesFile);
    }

    // -------------------------------------------------------------------------
    // Load / Save
    // -------------------------------------------------------------------------

    public void loadData() {
        cyclesConfig = YamlConfiguration.loadConfiguration(cyclesFile);
        currentCycleNumber       = cyclesConfig.getInt("current-cycle", 1);
        exclusivePeriodActive    = cyclesConfig.getBoolean("exclusive-period-active", false);
        exclusivePeriodStartTime = cyclesConfig.getLong("exclusive-period-start", 0);
        cycleEndPending          = cyclesConfig.getBoolean("cycle-end-pending", false);
        cyclePreConfirmed        = cyclesConfig.getBoolean("cycle-pre-confirmed", false);
        cycles.clear();

        ConfigurationSection sec = cyclesConfig.getConfigurationSection("cycles");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                try {
                    int num = Integer.parseInt(key);
                    int sx = sec.getInt(key + ".spawn-x", 0);
                    int sz = sec.getInt(key + ".spawn-z", 0);
                    long st = sec.getLong(key + ".start-time", System.currentTimeMillis());
                    CycleData cd = new CycleData(num, st, sx, sz);
                    cd.setName(sec.getString(key + ".name"));
                    cd.setLoginMessage(sec.getString(key + ".login-message"));
                    cycles.put(num, cd);
                } catch (NumberFormatException ignored) {}
            }
        }

        // Bootstrap cycle 1 if the file was empty
        if (cycles.isEmpty()) {
            World world = getConfiguredWorld();
            int ix = world != null ? (int) world.getSpawnLocation().getX() : 0;
            int iz = world != null ? (int) world.getSpawnLocation().getZ() : 0;
            cycles.put(1, new CycleData(1, System.currentTimeMillis(), ix, iz));
            currentCycleNumber = 1;
            saveData();
        }
    }

    public void saveData() {
        cyclesConfig.set("current-cycle", currentCycleNumber);
        cyclesConfig.set("exclusive-period-active", exclusivePeriodActive);
        cyclesConfig.set("exclusive-period-start", exclusivePeriodStartTime);
        cyclesConfig.set("cycle-end-pending", cycleEndPending);
        cyclesConfig.set("cycle-pre-confirmed", cyclePreConfirmed);
        for (Map.Entry<Integer, CycleData> e : cycles.entrySet()) {
            String path = "cycles." + e.getKey();
            CycleData cd = e.getValue();
            cyclesConfig.set(path + ".spawn-x", cd.getSpawnX());
            cyclesConfig.set(path + ".spawn-z", cd.getSpawnZ());
            cyclesConfig.set(path + ".start-time", cd.getStartTimeMillis());
            cyclesConfig.set(path + ".name", cd.getName());
            cyclesConfig.set(path + ".login-message", cd.getLoginMessage());
        }
        try {
            cyclesConfig.save(cyclesFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save cycles.yml", e);
        }
    }

    // -------------------------------------------------------------------------
    // Timer
    // -------------------------------------------------------------------------

    public void startTimerTask() {
        timerTask = new BukkitRunnable() {
            @Override
            public void run() { checkCycleTimer(); }
        }.runTaskTimer(plugin, 20L * 60, 20L * 60 * 5);
    }

    public void stopTimerTask() {
        if (timerTask != null) {
            timerTask.cancel();
            timerTask = null;
        }
    }

    private void checkCycleTimer() {
        CycleData current = getCurrentCycle();
        if (current == null) return;

        // --- State 1: timer elapsed, waiting for admin confirmation ---
        if (cycleEndPending) {
            notifyOpsCyclePending();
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
                    .getString("cycle-warning-message", "§e§lCycle {cycle} ends in {days} day(s)!")
                    .replace("{cycle}", String.valueOf(currentCycleNumber))
                    .replace("{days}", String.valueOf(days));
                broadcast(msg);
            }
        }

        if (remaining <= 0) {
            if (cyclePreConfirmed) {
                cyclePreConfirmed = false;
                cycleEndPending = false;
                saveData();
                startNewCycle();
            } else {
                markCycleEndPending();
            }
            return;
        }

        checkExclusivePeriodTimer();
    }

    /** Called when the auto-timer runs out — parks the cycle in pending state. */
    private void markCycleEndPending() {
        cycleEndPending = true;
        saveData();
        CycleData cd = getCurrentCycle();
        String name = cd != null ? cd.getDisplayName() : "Cycle " + currentCycleNumber;
        broadcast(sep("CYCLE OVER", "§6"));
        broadcast("§6  " + name + " §eis over. §7An admin will decide when to continue with §e/cycle confirm§7.");
        notifyOpsCyclePending();
    }

    /** Sends a direct reminder to all online ops (and console) that confirmation is needed. */
    private void notifyOpsCyclePending() {
        Component msg = Component.text("[CycleMC] Cycle " + currentCycleNumber +
            " ended — use /cycle confirm to approve the transition.")
            .color(NamedTextColor.GOLD);
        Bukkit.getOnlinePlayers().stream()
            .filter(p -> p.hasPermission("cyclemc.admin"))
            .forEach(p -> p.sendMessage(msg));
        Bukkit.getConsoleSender().sendMessage(msg);
    }

    public void confirmCycleEnd() {
        CycleData cd = getCurrentCycle();
        String name = cd != null ? cd.getDisplayName() : "Cycle " + currentCycleNumber;
        if (cycleEndPending) {
            // Timer already expired — fire the transition now
            cycleEndPending = false;
            cyclePreConfirmed = false;
            saveData();
            broadcast(sep("CYCLE END INCOMING", "§c"));
            broadcast("§c  " + name + " §7is ending — a new beginning starts now.");
            startNewCycle();
        } else {
            // Pre-confirm: cycle still running, will fire when timer hits zero
            cyclePreConfirmed = true;
            saveData();
            long remaining = getTimeRemainingMillis();
            broadcast(sep("END OF CYCLE APPROVED", "§6"));
            broadcast("§e  " + name + " §7will end when its timer expires in §e" + formatDuration(remaining) + "§7.");
        }
    }

    public boolean cancelCycleEnd() {
        if (!cycleEndPending && !cyclePreConfirmed) return false;
        cycleEndPending = false;
        cyclePreConfirmed = false;
        saveData();
        CycleData cd = getCurrentCycle();
        String name = cd != null ? cd.getDisplayName() : "Cycle " + currentCycleNumber;
        broadcast(sep("CYCLE CONTINUING", "§a"));
        broadcast("§a  The cycle " + name + " §7will go on");
        return true;
    }

    public boolean isCycleEndPending()    { return cycleEndPending; }
    public boolean isCyclePreConfirmed()  { return cyclePreConfirmed; }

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
    // Cycle Transition
    // -------------------------------------------------------------------------

    public void startNewCycle() {
        stopTimerTask();

        World world = getConfiguredWorld();
        if (world == null) {
            plugin.getLogger().severe("Configured world not found — cannot start new cycle.");
            startTimerTask();
            return;
        }

        int endingCycle = currentCycleNumber;
        boolean archiveInv = "archive".equals(plugin.getConfig().getString("inventory-mode", "archive"));
        boolean resetAdv = plugin.getConfig().getBoolean("reset-advancements", false);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (archiveInv) {
                archivePlayerInventory(p, endingCycle);
                p.sendMessage(Component.text("Your inventory has been archived for Cycle " + endingCycle +
                    ". Use /cycle claim " + endingCycle + " to recover it.")
                    .color(NamedTextColor.GOLD));
            }
            archivePlayerAdvancements(p, endingCycle);
            if (resetAdv) {
                resetPlayerAdvancements(p);
                PlayerCycleData pcd = loadPlayerCycleData(p.getUniqueId());
                pcd.setNeedsAdvancementReset(false);
                savePlayerCycleData(pcd);
            }
        }

        CycleData endingCd = cycles.get(endingCycle);
        String endingName = endingCd != null ? endingCd.getDisplayName() : "Cycle " + endingCycle;
        broadcast(sep("CYCLE ENDING", "§c"));
        broadcast("§c  " + endingName + " §7ends in §c§l30 seconds§7!");
        broadcast("§7  The new cycle zone is being prepared...");

        new BukkitRunnable() {
            @Override
            public void run() { executeTransition(world); }
        }.runTaskLater(plugin, 20L * 30);
    }

    private void executeTransition(World world) {
        int newCycle  = currentCycleNumber + 1;
        int[] coords  = computeCycleSpawn(newCycle);
        int newSpawnX = coords[0];
        int newSpawnZ = coords[1];

        String compassName = getCompassName(newCycle);
        String ringLabel   = getRingLabel(newCycle);
        broadcast(sep("PREPARING NEW CYCLE", "§6"));
        broadcast("§7  Pre-generating §eCycle " + newCycle + "§7 zone...");
        broadcast("§7  Location: §f" + ringLabel + ", " + compassName + " §8(§f" + newSpawnX + ", " + newSpawnZ + "§8)");

        int radius = plugin.getConfig().getInt("pre-generate-radius-chunks", 16);
        preGenerateChunks(world, newSpawnX, newSpawnZ, radius,
            () -> finalizeTransition(world, newCycle, newSpawnX, newSpawnZ));
    }

    /**
     * Computes the spawn coordinates for a given cycle number.
     *
     * Cycle 1  → original world (0, 0 relative to world spawn)
     * Cycles 2–9  → ring 4 midpoint, 8 compass directions
     * Cycles 10–17 → ring 6 midpoint, same 8 directions
     * Cycles 18–25 → ring 8 midpoint, same 8 directions
     * Beyond cycle 25 → extrapolated rings at the same angular spacing
     *
     * Compass order (clockwise from North): N, NE, E, SE, S, SW, W, NW
     * Minecraft axes: North = -Z, East = +X
     */
    private int[] computeCycleSpawn(int cycleNumber) {
        if (cycleNumber <= 1) {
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

        int idx        = cycleNumber - 2; // 0-based index for cycle 2+
        int ringIdx    = idx / 8;         // which ring pass
        int compassIdx = idx % 8;         // 0=N, 1=NE, 2=E, 3=SE, 4=S, 5=SW, 6=W, 7=NW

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

    private String getCompassName(int cycleNumber) {
        if (cycleNumber <= 1) return "Origin";
        int compassIdx = (cycleNumber - 2) % 8;
        return COMPASS_NAMES[compassIdx];
    }

    private String getRingLabel(int cycleNumber) {
        if (cycleNumber <= 1) return "Cycle 1 (origin)";
        List<Integer> rings = plugin.getConfig().getIntegerList("ring-midpoints");
        if (rings.isEmpty()) rings = List.of(11264, 17408, 23552);
        int ringPass = (cycleNumber - 2) / 8;
        if (ringPass < rings.size()) {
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

    private void finalizeTransition(World world, int newCycle, int newSpawnX, int newSpawnZ) {
        int safeY = world.getHighestBlockYAt(newSpawnX, newSpawnZ, HeightMap.WORLD_SURFACE) + 1;
        Location newSpawnLoc = new Location(world, newSpawnX + 0.5, safeY, newSpawnZ + 0.5);

        currentCycleNumber = newCycle;
        cycleEndPending    = false;
        CycleData newCd = new CycleData(newCycle, System.currentTimeMillis(), newSpawnX, newSpawnZ);
        // Pick up any name / login-message pre-set by an admin before this cycle started
        newCd.setName(cyclesConfig.getString("cycles." + newCycle + ".name"));
        newCd.setLoginMessage(cyclesConfig.getString("cycles." + newCycle + ".login-message"));
        cycles.put(newCycle, newCd);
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
                broadcast("§5  ❖ §5Stronghold located near spawn at §d" +
                    sh.getBlockX() + ", " + sh.getBlockZ() + "§5!");
            }
        } catch (Exception ignored) {}

        // Broadcast cycle start message
        String startMsg = plugin.getConfig()
            .getString("cycle-start-message", "§6§lCycle {cycle} has begun! New world at {x}, {z}!")
            .replace("{cycle}", newCd.getDisplayName())
            .replace("{x}", String.valueOf(newSpawnX))
            .replace("{z}", String.valueOf(newSpawnZ));
        broadcast(startMsg);

        // Notify online players and update their cycle data
        for (Player p : Bukkit.getOnlinePlayers()) {
            sendNewCycleNotification(p, newCycle, newSpawnX, newSpawnZ);
            PlayerCycleData pcd = loadPlayerCycleData(p.getUniqueId());
            pcd.setLastKnownCycle(newCycle);
            pcd.setNeedsTeleport(false);
            savePlayerCycleData(pcd);
        }

        // Mark offline players so they get the notification on next login
        markOfflinePlayersForUpdate(newCycle);

        // Start exclusive period if configured
        if (plugin.getConfig().getBoolean("exclusive-period.enabled", true)) {
            startExclusivePeriod();
        }

        // Respawn the Ender Dragon for the new cycle
        if (plugin.getConfig().getBoolean("reset-dragon-on-new-cycle", true)) {
            resetEnderDragon();
        }

        startTimerTask();
        plugin.getLogger().info("Cycle " + newCycle + " started at X=" + newSpawnX + " Z=" + newSpawnZ);
    }

    // -------------------------------------------------------------------------
    // Exclusive Period
    // -------------------------------------------------------------------------

    public void startExclusivePeriod() {
        exclusivePeriodActive = true;
        exclusivePeriodStartTime = System.currentTimeMillis();
        saveData();
        broadcast(sep("EXCLUSIVE PERIOD", "§5"));
        broadcast("§d  Access is restricted — the cycle is not yet fully open.");
        broadcast("§7  Slay the §5Ender Dragon §7to unlock §eclaims §7and §epast-cycle travel§7.");
    }

    public void endExclusivePeriod() {
        if (!exclusivePeriodActive) return;
        exclusivePeriodActive = false;
        saveData();
        broadcast(sep("ACCESS UNLOCKED", "§a"));
        broadcast("§a  The Ender Dragon has fallen — the cycle is now fully open!");
        broadcast("§a  Use §e/cycle claim §ato recover your past-cycle inventory.");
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
                plugin.getLogger().info("Ender Dragon respawn initiated for Cycle " + currentCycleNumber + ".");
                broadcast("§5  ◆ §5The cycle begins again, the §dEnder Dragon §5emerges once more§7...");
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Could not reset Ender Dragon: " + e.getMessage());
        }
    }

    private void sendNewCycleNotification(Player player, int cycle, int spawnX, int spawnZ) {
        CycleData cd = cycles.get(cycle);
        String displayName = cd != null ? cd.getDisplayName() : "Cycle " + cycle;
        player.sendMessage(Component.text(displayName + " has started! ")
            .color(NamedTextColor.GOLD)
            .append(Component.text("[Teleport to new spawn]")
                .color(NamedTextColor.GREEN)
                .clickEvent(ClickEvent.runCommand("/cycle tp current"))
                .hoverEvent(HoverEvent.showText(
                    Component.text("Go to " + displayName + " spawn: " + spawnX + ", " + spawnZ)))));
    }

    private void markOfflinePlayersForUpdate(int newCycle) {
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
                if (cfg.getInt("last-known-cycle", 1) < newCycle) {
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

    public void archivePlayerInventory(Player player, int cycle) {
        File dir = new File(plugin.getDataFolder(), "inventories/cycle_" + cycle);
        dir.mkdirs();
        File file = new File(dir, player.getUniqueId() + ".yml");

        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("archived-at", System.currentTimeMillis());
        cfg.set("cycle", cycle);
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

    public boolean claimCycleInventory(Player player, int cycle) {
        File file = new File(plugin.getDataFolder(),
            "inventories/cycle_" + cycle + "/" + player.getUniqueId() + ".yml");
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

    public List<Integer> getClaimableCycles(UUID playerUuid) {
        List<Integer> result = new ArrayList<>();
        File invDir = new File(plugin.getDataFolder(), "inventories");
        if (!invDir.exists()) return result;

        File[] dirs = invDir.listFiles(File::isDirectory);
        if (dirs == null) return result;

        for (File dir : dirs) {
            if (!dir.getName().startsWith("cycle_")) continue;
            if (!new File(dir, playerUuid + ".yml").exists()) continue;
            try {
                result.add(Integer.parseInt(dir.getName().substring(6)));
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

    public PlayerCycleData loadPlayerCycleData(UUID uuid) {
        File dir = new File(plugin.getDataFolder(), "playerdata");
        dir.mkdirs();
        File file = new File(dir, uuid + ".yml");
        if (!file.exists()) return new PlayerCycleData(uuid, currentCycleNumber, false, false);

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        return new PlayerCycleData(uuid,
            cfg.getInt("last-known-cycle", currentCycleNumber),
            cfg.getBoolean("needs-teleport", false),
            cfg.getBoolean("needs-advancement-reset", false));
    }

    public void savePlayerCycleData(PlayerCycleData data) {
        File dir = new File(plugin.getDataFolder(), "playerdata");
        dir.mkdirs();
        File file = new File(dir, data.getPlayerUuid() + ".yml");

        YamlConfiguration cfg = loadOrCreatePlayerConfig(file);
        cfg.set("last-known-cycle", data.getLastKnownCycle());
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
        PlayerCycleData pcd = loadPlayerCycleData(player.getUniqueId());
        boolean missedCycle = pcd.isNeedsTeleport() || pcd.getLastKnownCycle() < currentCycleNumber;
        CycleData cd = getCurrentCycle();

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;

            if ((cd != null && missedCycle) || pcd.isNeedsAdvancementReset()) {
                if (pcd.isNeedsAdvancementReset()) {
                    archivePlayerAdvancements(player, pcd.getLastKnownCycle());
                    resetPlayerAdvancements(player);
                    pcd.setNeedsAdvancementReset(false);
                }
                if (missedCycle && cd != null) {
                    String displayName = cd.getDisplayName();
                    player.sendMessage(Component.text(displayName + " started while you were away! ")
                        .color(NamedTextColor.GOLD)
                        .append(Component.text("[Teleport to spawn]")
                            .color(NamedTextColor.GREEN)
                            .clickEvent(ClickEvent.runCommand("/cycle tp current"))
                            .hoverEvent(HoverEvent.showText(
                                Component.text(displayName + " spawn: " + cd.getSpawnX() + ", " + cd.getSpawnZ())))));
                }
                pcd.setNeedsTeleport(false);
                pcd.setLastKnownCycle(currentCycleNumber);
                savePlayerCycleData(pcd);
            }

            // Show the current cycle's login message on every join
            if (cd != null && cd.getLoginMessage() != null) {
                player.sendMessage(LegacyComponentSerializer.legacySection().deserialize(cd.getLoginMessage()));
            }
        }, 20L);
    }

    public void onPlayerQuit(Player player) {
        PlayerCycleData pcd = loadPlayerCycleData(player.getUniqueId());
        pcd.setLastKnownCycle(currentCycleNumber);
        savePlayerCycleData(pcd);
    }

    // -------------------------------------------------------------------------
    // Milestones
    // -------------------------------------------------------------------------

    public void recordPlayerMilestone(UUID uuid, String milestone) {
        File file = playerDataFile(uuid);
        YamlConfiguration cfg = loadOrCreatePlayerConfig(file);
        String path = "milestones." + currentCycleNumber + "." + milestone;
        if (!cfg.contains(path)) {
            cfg.set(path, System.currentTimeMillis());
            try { cfg.save(file); } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to save milestone for " + uuid, e);
            }
        }
    }

    public boolean hasPlayerMilestone(UUID uuid, int cycle, String milestone) {
        File file = playerDataFile(uuid);
        if (!file.exists()) return false;
        return YamlConfiguration.loadConfiguration(file).contains("milestones." + cycle + "." + milestone);
    }

    public Map<String, Long> getPlayerMilestones(UUID uuid, int cycle) {
        File file = playerDataFile(uuid);
        if (!file.exists()) return Map.of();
        ConfigurationSection sec = YamlConfiguration.loadConfiguration(file)
            .getConfigurationSection("milestones." + cycle);
        if (sec == null) return Map.of();
        Map<String, Long> result = new LinkedHashMap<>();
        for (String key : sec.getKeys(false)) {
            result.put(key, sec.getLong(key));
        }
        return result;
    }

    public void recordGlobalMilestone(String milestone) {
        File file = cyclesFile;
        YamlConfiguration cfg = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        String path = "cycles." + currentCycleNumber + ".milestones." + milestone;
        if (!cfg.contains(path)) {
            cfg.set(path, System.currentTimeMillis());
            try { cfg.save(file); } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to save global milestone", e);
            }
        }
    }

    public Map<String, Long> getGlobalMilestones(int cycle) {
        if (!cyclesFile.exists()) return Map.of();
        ConfigurationSection sec = YamlConfiguration.loadConfiguration(cyclesFile)
            .getConfigurationSection("cycles." + cycle + ".milestones");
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

    public void archivePlayerAdvancements(Player player, int cycle) {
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
        cfg.set("advancements." + cycle, earned);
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
    public List<String> getArchivedAdvancements(UUID uuid, int cycle) {
        File file = playerDataFile(uuid);
        if (!file.exists()) return List.of();
        Object raw = YamlConfiguration.loadConfiguration(file).get("advancements." + cycle);
        if (raw instanceof List<?> list) {
            return (List<String>) list;
        }
        return List.of();
    }

    // -------------------------------------------------------------------------
    // Cycle Metadata (name / login message)
    // -------------------------------------------------------------------------

    public void setCycleName(int cycle, String name) {
        CycleData cd = cycles.get(cycle);
        if (cd != null) cd.setName(name);
        // Always persist so pre-set names survive before the cycle starts
        cyclesConfig.set("cycles." + cycle + ".name", (name != null && !name.isBlank()) ? name : null);
        try { cyclesConfig.save(cyclesFile); } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to save cycle name", e);
        }
    }

    public void setCycleLoginMessage(int cycle, String msg) {
        CycleData cd = cycles.get(cycle);
        if (cd != null) cd.setLoginMessage(msg);
        cyclesConfig.set("cycles." + cycle + ".login-message", (msg != null && !msg.isBlank()) ? msg : null);
        try { cyclesConfig.save(cyclesFile); } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to save cycle login message", e);
        }
    }

    // -------------------------------------------------------------------------
    // Accessors
    // -------------------------------------------------------------------------

    public World getConfiguredWorld() {
        return Bukkit.getWorld(plugin.getConfig().getString("world-name", "world"));
    }

    public CycleData getCurrentCycle()    { return cycles.get(currentCycleNumber); }

    public int getCurrentCycleNumber()    { return currentCycleNumber; }

    public CycleData getCycleData(int cycle) { return cycles.get(cycle); }

    public Map<Integer, CycleData> getAllCycles() { return Collections.unmodifiableMap(cycles); }

    public long getCycleDurationMillis() {
        return (long) plugin.getConfig().getInt("cycle-duration-days", 60) * 24 * 60 * 60 * 1000L;
    }

    public long getTimeRemainingMillis() {
        CycleData cd = getCurrentCycle();
        if (cd == null) return 0;
        return Math.max(0, cd.getStartTimeMillis() + getCycleDurationMillis() - System.currentTimeMillis());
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

    public Location getCycleSpawnLocation(int cycleNumber) {
        CycleData cd = cycles.get(cycleNumber);
        if (cd == null) return null;
        World world = getConfiguredWorld();
        if (world == null) return null;
        int y = world.getHighestBlockYAt(cd.getSpawnX(), cd.getSpawnZ(), HeightMap.WORLD_SURFACE) + 1;
        return new Location(world, cd.getSpawnX() + 0.5, y, cd.getSpawnZ() + 0.5);
    }
}
