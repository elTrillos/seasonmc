package com.strillos.cyclemc;

import com.strillos.cyclemc.api.ApiServer;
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
    private ApiServer apiServer;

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

        apiServer = new ApiServer(this);
        apiServer.start();

        getLogger().info("CycleMC enabled — current cycle: " + cycleManager.getCurrentCycleNumber());
    }

    @Override
    public void onDisable() {
        // Stopped before the manager saves: the refresh task reads cycle
        // state every tick, and there is no reason to leave it running
        // against data that is on its way out.
        if (apiServer != null) {
            apiServer.stop();
            apiServer = null;
        }
        if (cycleManager != null) {
            cycleManager.stopTimerTask();
            cycleManager.saveData();
        }
        getLogger().info("CycleMC disabled.");
    }

    public static CyclePlugin getInstance() { return instance; }
    public CycleManager getCycleManager()   { return cycleManager; }
    public ApiServer getApiServer()         { return apiServer; }

    /**
     * Applies config changes to the HTTP endpoint by cycling it. Port,
     * token and bind address are all read at start(), so a plain
     * reloadConfig() would leave the old listener in place with the old
     * settings and quietly disagree with the file on disk.
     */
    public void restartApiServer() {
        if (apiServer != null) apiServer.stop();
        apiServer = new ApiServer(this);
        apiServer.start();
    }
}
