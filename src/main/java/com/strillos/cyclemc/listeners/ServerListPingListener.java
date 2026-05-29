package com.strillos.cyclemc.listeners;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import com.strillos.cyclemc.CycleManager;
import com.strillos.cyclemc.CyclePlugin;
import com.strillos.cyclemc.data.CycleData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.concurrent.TimeUnit;

public class ServerListPingListener implements Listener {

    private final CyclePlugin plugin;

    public ServerListPingListener(CyclePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPing(PaperServerListPingEvent event) {
        CycleManager cm = plugin.getCycleManager();
        CycleData cd = cm.getCurrentCycle();
        if (cd == null) return;

        String displayName = cd.getDisplayName();

        Component line1;
        Component line2;

        if (cm.isExclusivePeriodActive()) {
            line1 = Component.text("⚔ ", NamedTextColor.DARK_PURPLE)
                .append(Component.text(displayName, NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Exclusive Period Active", NamedTextColor.LIGHT_PURPLE));
            line2 = Component.text("  Slay the Ender Dragon to unlock claims and past-cycle travel", NamedTextColor.GRAY);
        } else if (cm.isCycleEndPending()) {
            line1 = Component.text("◆ ", NamedTextColor.GOLD)
                .append(Component.text(displayName, NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Waiting for cycle transition", NamedTextColor.YELLOW));
            line2 = subtitle(cd);
        } else {
            long remaining = cm.getTimeRemainingMillis();
            long days  = TimeUnit.MILLISECONDS.toDays(remaining);
            long hours = TimeUnit.MILLISECONDS.toHours(remaining) % 24;
            String timeLeft = days > 0 ? days + "d " + hours + "h" : hours + "h";

            line1 = Component.text("◆ ", NamedTextColor.GOLD)
                .append(Component.text(displayName, NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Ends in ", NamedTextColor.GRAY))
                .append(Component.text(timeLeft, NamedTextColor.YELLOW));
            line2 = subtitle(cd);
        }

        event.motd(line1.append(Component.newline()).append(line2));
    }

    private static Component subtitle(CycleData cd) {
        String msg = cd.getLoginMessage();
        if (msg != null) {
            return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
                .legacySection().deserialize("  " + msg);
        }
        return Component.text("  Type /cycle help to get started", NamedTextColor.DARK_GRAY);
    }
}
