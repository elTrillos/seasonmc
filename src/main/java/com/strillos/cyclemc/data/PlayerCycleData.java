package com.strillos.cyclemc.data;

import java.util.UUID;

public class PlayerCycleData {

    private final UUID playerUuid;
    private int lastKnownCycle;
    private boolean needsTeleport;
    private boolean needsAdvancementReset;

    public PlayerCycleData(UUID playerUuid, int lastKnownCycle, boolean needsTeleport, boolean needsAdvancementReset) {
        this.playerUuid = playerUuid;
        this.lastKnownCycle = lastKnownCycle;
        this.needsTeleport = needsTeleport;
        this.needsAdvancementReset = needsAdvancementReset;
    }

    public UUID getPlayerUuid()                    { return playerUuid; }
    public int getLastKnownCycle()                 { return lastKnownCycle; }
    public boolean isNeedsTeleport()               { return needsTeleport; }
    public boolean isNeedsAdvancementReset()       { return needsAdvancementReset; }

    public void setLastKnownCycle(int v)           { this.lastKnownCycle = v; }
    public void setNeedsTeleport(boolean v)        { this.needsTeleport = v; }
    public void setNeedsAdvancementReset(boolean v){ this.needsAdvancementReset = v; }
}
