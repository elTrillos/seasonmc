package com.strillos.seasonsmc.data;

import java.util.UUID;

public class PlayerSeasonData {

    private final UUID playerUuid;
    private int lastKnownSeason;
    private boolean needsTeleport;
    private boolean needsAdvancementReset;

    public PlayerSeasonData(UUID playerUuid, int lastKnownSeason, boolean needsTeleport, boolean needsAdvancementReset) {
        this.playerUuid = playerUuid;
        this.lastKnownSeason = lastKnownSeason;
        this.needsTeleport = needsTeleport;
        this.needsAdvancementReset = needsAdvancementReset;
    }

    public UUID getPlayerUuid()                  { return playerUuid; }
    public int getLastKnownSeason()              { return lastKnownSeason; }
    public boolean isNeedsTeleport()             { return needsTeleport; }
    public boolean isNeedsAdvancementReset()     { return needsAdvancementReset; }

    public void setLastKnownSeason(int v)        { this.lastKnownSeason = v; }
    public void setNeedsTeleport(boolean v)      { this.needsTeleport = v; }
    public void setNeedsAdvancementReset(boolean v){ this.needsAdvancementReset = v; }
}
