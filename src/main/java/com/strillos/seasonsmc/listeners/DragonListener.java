package com.strillos.seasonsmc.listeners;

import com.strillos.seasonsmc.SeasonsPlugin;
import org.bukkit.entity.EnderDragon;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

public class DragonListener implements Listener {

    private final SeasonsPlugin plugin;

    public DragonListener(SeasonsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof EnderDragon)) return;

        plugin.getSeasonManager().recordGlobalMilestone("dragon-killed");

        if (plugin.getConfig().getBoolean("exclusive-period.end-on-dragon-kill", true)
                && plugin.getSeasonManager().isExclusivePeriodActive()) {
            plugin.getSeasonManager().endExclusivePeriod();
        }
    }
}
