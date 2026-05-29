package com.strillos.cyclemc;

import com.strillos.cyclemc.commands.CycleCommandExecutor;
import com.strillos.cyclemc.listeners.DragonListener;
import com.strillos.cyclemc.listeners.MilestoneListener;
import com.strillos.cyclemc.listeners.PlayerListener;
import com.strillos.cyclemc.listeners.ServerListPingListener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;

public class CyclePlugin extends JavaPlugin {

    private static CyclePlugin instance;
    private CycleManager cycleManager;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();

        cycleManager = new CycleManager(this);
        cycleManager.loadData();
        cycleManager.startTimerTask();

        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);
        getServer().getPluginManager().registerEvents(new DragonListener(this), this);
        getServer().getPluginManager().registerEvents(new MilestoneListener(this), this);
        getServer().getPluginManager().registerEvents(new ServerListPingListener(this), this);

        CycleCommandExecutor executor = new CycleCommandExecutor(this);
        Objects.requireNonNull(getCommand("cycle")).setExecutor(executor);
        Objects.requireNonNull(getCommand("cycle")).setTabCompleter(executor);

        getLogger().info("CycleMC enabled — current cycle: " + cycleManager.getCurrentCycleNumber());
    }

    @Override
    public void onDisable() {
        if (cycleManager != null) {
            cycleManager.stopTimerTask();
            cycleManager.saveData();
        }
        getLogger().info("CycleMC disabled.");
    }

    public static CyclePlugin getInstance() { return instance; }
    public CycleManager getCycleManager()   { return cycleManager; }
}
