package com.strillos.cyclemc.listeners;

import com.strillos.cyclemc.CyclePlugin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wither;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;

public class MilestoneListener implements Listener {

    private final CyclePlugin plugin;

    public MilestoneListener(CyclePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        String env = player.getWorld().getEnvironment().name().toLowerCase();
        switch (env) {
            case "nether" -> plugin.getCycleManager()
                .recordPlayerMilestone(player.getUniqueId(), "entered-nether");
            case "the_end" -> plugin.getCycleManager()
                .recordPlayerMilestone(player.getUniqueId(), "entered-end");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Wither)) return;
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            plugin.getCycleManager().recordPlayerMilestone(killer.getUniqueId(), "killed-wither");
        }
        plugin.getCycleManager().recordGlobalMilestone("wither-killed");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        int cycle = plugin.getCycleManager().getCurrentCycleNumber();
        if (!plugin.getCycleManager().hasPlayerMilestone(player.getUniqueId(), cycle, "first-death")) {
            plugin.getCycleManager().recordPlayerMilestone(player.getUniqueId(), "first-death");
        }
    }
}
