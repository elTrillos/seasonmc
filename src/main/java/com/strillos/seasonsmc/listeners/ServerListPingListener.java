package com.strillos.seasonsmc.listeners;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import com.strillos.seasonsmc.SeasonManager;
import com.strillos.seasonsmc.SeasonsPlugin;
import com.strillos.seasonsmc.data.SeasonData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.concurrent.TimeUnit;

public class ServerListPingListener implements Listener {

    private final SeasonsPlugin plugin;

    public ServerListPingListener(SeasonsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPing(PaperServerListPingEvent event) {
        SeasonManager sm = plugin.getSeasonManager();
        SeasonData sd = sm.getCurrentSeason();
        if (sd == null) return;

        String displayName = sd.getDisplayName();

        Component line1;
        Component line2;

        if (sm.isExclusivePeriodActive()) {
            line1 = Component.text("⚔ ", NamedTextColor.DARK_PURPLE)
                .append(Component.text(displayName, NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Exclusive Period Active", NamedTextColor.LIGHT_PURPLE));
            line2 = Component.text("  Slay the Ender Dragon to unlock claims and past-season travel", NamedTextColor.GRAY);
        } else if (sm.isSeasonEndPending()) {
            line1 = Component.text("◆ ", NamedTextColor.GOLD)
                .append(Component.text(displayName, NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Waiting for season transition", NamedTextColor.YELLOW));
            line2 = subtitle(sd);
        } else {
            long remaining = sm.getTimeRemainingMillis();
            long days  = TimeUnit.MILLISECONDS.toDays(remaining);
            long hours = TimeUnit.MILLISECONDS.toHours(remaining) % 24;
            String timeLeft = days > 0 ? days + "d " + hours + "h" : hours + "h";

            line1 = Component.text("◆ ", NamedTextColor.GOLD)
                .append(Component.text(displayName, NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Ends in ", NamedTextColor.GRAY))
                .append(Component.text(timeLeft, NamedTextColor.YELLOW));
            line2 = subtitle(sd);
        }

        event.motd(line1.append(Component.newline()).append(line2));
    }

    private static Component subtitle(SeasonData sd) {
        String msg = sd.getLoginMessage();
        if (msg != null) {
            return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
                .legacySection().deserialize("  " + msg);
        }
        return Component.text("  Type /season help to get started", NamedTextColor.DARK_GRAY);
    }
}
