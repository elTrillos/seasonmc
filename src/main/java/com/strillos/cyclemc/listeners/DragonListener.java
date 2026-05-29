package com.strillos.cyclemc.listeners;

import com.strillos.cyclemc.CyclePlugin;
import org.bukkit.entity.EnderDragon;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

public class DragonListener implements Listener {

    private final CyclePlugin plugin;

    public DragonListener(CyclePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof EnderDragon)) return;

        plugin.getCycleManager().recordGlobalMilestone("dragon-killed");

        if (plugin.getConfig().getBoolean("exclusive-period.end-on-dragon-kill", true)
                && plugin.getCycleManager().isExclusivePeriodActive()) {
            plugin.getCycleManager().endExclusivePeriod();
        }
    }
}
