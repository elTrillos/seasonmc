package com.strillos.cyclemc.api;

import com.strillos.cyclemc.CycleManager;
import com.strillos.cyclemc.CyclePlugin;
import com.strillos.cyclemc.data.CycleData;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pre-rendered JSON payloads for {@link ApiServer}.
 *
 * The Bukkit API is main-thread-only, and HTTP handlers run on their own
 * threads — so the handlers never touch Bukkit at all. A repeating task on the
 * main thread renders each payload to a string, and the handlers do nothing but
 * hand back the last string they were given.
 *
 * That ordering is the whole point of this class. It means a slow or stalled
 * HTTP client can never hold up a tick, and a burst of requests costs no more
 * main-thread work than a single one — which matters for a monitoring endpoint,
 * since a dashboard polling on a timer is exactly the traffic shape that would
 * otherwise punish the server it is measuring.
 *
 * Payloads read as null until the first refresh lands.
 */
public final class Snapshots {

    private final CyclePlugin plugin;

    private final AtomicReference<String> stats   = new AtomicReference<>();
    private final AtomicReference<String> players = new AtomicReference<>();
    private final AtomicReference<String> cycle   = new AtomicReference<>();

    public Snapshots(CyclePlugin plugin) {
        this.plugin = plugin;
    }

    public String stats()   { return stats.get();   }
    public String players() { return players.get(); }
    public String cycle()   { return cycle.get();   }

    /** Renders every payload. Must run on the main thread. */
    public void refresh() {
        stats.set(buildStats());
        players.set(buildPlayers());
        cycle.set(buildCycle());
    }

    // ── /stats ──────────────────────────────────────────────────────────────

    private String buildStats() {
        double[] tps = Bukkit.getServer().getTPS();
        Runtime rt = Runtime.getRuntime();

        Json worlds = Json.arr();
        for (World w : Bukkit.getWorlds()) {
            worlds.add(Json.obj()
                .put("name", w.getName())
                .put("environment", w.getEnvironment().name())
                .put("players", w.getPlayers().size())
                .put("loaded_chunks", w.getLoadedChunks().length)
                .put("entities", w.getEntities().size())
                .put("time", w.getTime())
                .put("full_time", w.getFullTime())
                .put("storm", w.hasStorm())
                .put("thundering", w.isThundering())
                .endObj());
        }

        // TPS is reported uncapped by the server; clamping to 20 keeps the
        // dashboard from rendering a 20.02 that means nothing to a reader.
        String tpsObj = Json.obj()
            .put("1m",  Json.round2(Math.min(tps[0], 20.0)))
            .put("5m",  Json.round2(Math.min(tps[1], 20.0)))
            .put("15m", Json.round2(Math.min(tps[2], 20.0)))
            .endObj();

        String memory = Json.obj()
            .put("max_bytes",   rt.maxMemory())
            .put("total_bytes", rt.totalMemory())
            .put("free_bytes",  rt.freeMemory())
            .put("used_bytes",  rt.totalMemory() - rt.freeMemory())
            .endObj();

        return Json.obj()
            .put("generated_at", System.currentTimeMillis())
            .put("version", Bukkit.getVersion())
            .put("bukkit_version", Bukkit.getBukkitVersion())
            .put("uptime_millis", ManagementFactory.getRuntimeMXBean().getUptime())
            .putRaw("tps", tpsObj)
            .put("mspt", Json.round2(Bukkit.getServer().getAverageTickTime()))
            .put("players_online", Bukkit.getOnlinePlayers().size())
            .put("players_max", Bukkit.getMaxPlayers())
            .putRaw("memory", memory)
            .putRaw("worlds", worlds.endArr())
            .endObj();
    }

    // ── /players ────────────────────────────────────────────────────────────

    private String buildPlayers() {
        Json arr = Json.arr();
        for (Player p : Bukkit.getOnlinePlayers()) {
            arr.add(Json.obj()
                .put("name", p.getName())
                .put("uuid", p.getUniqueId().toString())
                .put("world", p.getWorld().getName())
                .put("x", p.getLocation().getBlockX())
                .put("y", p.getLocation().getBlockY())
                .put("z", p.getLocation().getBlockZ())
                .put("ping", p.getPing())
                .put("gamemode", p.getGameMode().name())
                .put("health", Json.round2(p.getHealth()))
                .put("food_level", p.getFoodLevel())
                .put("level", p.getLevel())
                .put("op", p.isOp())
                // PLAY_ONE_MINUTE is misnamed upstream: it counts total ticks
                // played, not minutes.
                .put("play_time_ticks", p.getStatistic(Statistic.PLAY_ONE_MINUTE))
                .endObj());
        }

        return Json.obj()
            .put("generated_at", System.currentTimeMillis())
            .put("online", Bukkit.getOnlinePlayers().size())
            .put("max", Bukkit.getMaxPlayers())
            .putRaw("players", arr.endArr())
            .endObj();
    }

    // ── /cycle ──────────────────────────────────────────────────────────────

    private String buildCycle() {
        CycleManager cm = plugin.getCycleManager();
        if (cm == null) return null;

        CycleData current = cm.getCurrentCycle();
        long remaining = cm.getTimeRemainingMillis();

        Json all = Json.arr();
        for (Map.Entry<Integer, CycleData> e : cm.getAllCycles().entrySet()) {
            CycleData cd = e.getValue();
            all.add(Json.obj()
                .put("cycle", cd.getCycleNumber())
                .put("name", cd.getName())
                .put("display_name", cd.getDisplayName())
                .put("login_message", cd.getLoginMessage())
                .put("spawn_x", cd.getSpawnX())
                .put("spawn_z", cd.getSpawnZ())
                .put("start_time_millis", cd.getStartTimeMillis())
                .endObj());
        }

        Json j = Json.obj()
            .put("generated_at", System.currentTimeMillis())
            .put("current_cycle", cm.getCurrentCycleNumber())
            .put("duration_millis", cm.getCycleDurationMillis())
            .put("time_remaining_millis", remaining)
            .put("time_remaining_human", CycleManager.formatDuration(remaining))
            .put("exclusive_period_active", cm.isExclusivePeriodActive())
            .put("cycle_end_pending", cm.isCycleEndPending())
            .put("cycle_pre_confirmed", cm.isCyclePreConfirmed());

        if (current != null) {
            j.put("name", current.getName())
             .put("display_name", current.getDisplayName())
             .put("login_message", current.getLoginMessage())
             .put("spawn_x", current.getSpawnX())
             .put("spawn_z", current.getSpawnZ())
             .put("start_time_millis", current.getStartTimeMillis());
        }

        return j.putRaw("cycles", all.endArr()).endObj();
    }
}
