package com.strillos.seasonsmc;

import com.strillos.seasonsmc.commands.SeasonCommandExecutor;
import com.strillos.seasonsmc.listeners.DragonListener;
import com.strillos.seasonsmc.listeners.MilestoneListener;
import com.strillos.seasonsmc.listeners.PlayerListener;
import com.strillos.seasonsmc.listeners.ServerListPingListener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;

public class SeasonsPlugin extends JavaPlugin {

    private static SeasonsPlugin instance;
    private SeasonManager seasonManager;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();

        seasonManager = new SeasonManager(this);
        seasonManager.loadData();
        seasonManager.startTimerTask();

        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);
        getServer().getPluginManager().registerEvents(new DragonListener(this), this);
        getServer().getPluginManager().registerEvents(new MilestoneListener(this), this);
        getServer().getPluginManager().registerEvents(new ServerListPingListener(this), this);

        SeasonCommandExecutor executor = new SeasonCommandExecutor(this);
        Objects.requireNonNull(getCommand("season")).setExecutor(executor);
        Objects.requireNonNull(getCommand("season")).setTabCompleter(executor);

        getLogger().info("SeasonsMC enabled — current season: " + seasonManager.getCurrentSeasonNumber());
    }

    @Override
    public void onDisable() {
        if (seasonManager != null) {
            seasonManager.stopTimerTask();
            seasonManager.saveData();
        }
        getLogger().info("SeasonsMC disabled.");
    }

    public static SeasonsPlugin getInstance() { return instance; }
    public SeasonManager getSeasonManager()   { return seasonManager; }
}
