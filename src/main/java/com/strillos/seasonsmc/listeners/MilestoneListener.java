package com.strillos.seasonsmc.listeners;

import com.strillos.seasonsmc.SeasonsPlugin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wither;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;

public class MilestoneListener implements Listener {

    private final SeasonsPlugin plugin;

    public MilestoneListener(SeasonsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        String env = player.getWorld().getEnvironment().name().toLowerCase();
        switch (env) {
            case "nether" -> plugin.getSeasonManager()
                .recordPlayerMilestone(player.getUniqueId(), "entered-nether");
            case "the_end" -> plugin.getSeasonManager()
                .recordPlayerMilestone(player.getUniqueId(), "entered-end");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Wither)) return;
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            plugin.getSeasonManager().recordPlayerMilestone(killer.getUniqueId(), "killed-wither");
        }
        plugin.getSeasonManager().recordGlobalMilestone("wither-killed");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        int season = plugin.getSeasonManager().getCurrentSeasonNumber();
        if (!plugin.getSeasonManager().hasPlayerMilestone(player.getUniqueId(), season, "first-death")) {
            plugin.getSeasonManager().recordPlayerMilestone(player.getUniqueId(), "first-death");
        }
    }
}
