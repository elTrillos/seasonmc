package com.strillos.seasonsmc.data;

public class SeasonData {

    private final int seasonNumber;
    private final long startTimeMillis;
    private final int spawnX;
    private final int spawnZ;
    private String name;
    private String loginMessage;

    public SeasonData(int seasonNumber, long startTimeMillis, int spawnX, int spawnZ) {
        this.seasonNumber = seasonNumber;
        this.startTimeMillis = startTimeMillis;
        this.spawnX = spawnX;
        this.spawnZ = spawnZ;
    }

    public int getSeasonNumber()     { return seasonNumber; }
    public long getStartTimeMillis() { return startTimeMillis; }
    public int getSpawnX()           { return spawnX; }
    public int getSpawnZ()           { return spawnZ; }
    public String getName()          { return name; }
    public String getLoginMessage()  { return loginMessage; }

    public void setName(String name)                 { this.name = (name != null && !name.isBlank()) ? name : null; }
    public void setLoginMessage(String loginMessage) { this.loginMessage = (loginMessage != null && !loginMessage.isBlank()) ? loginMessage : null; }

    public String getDisplayName() {
        return name != null ? "Season " + seasonNumber + " — " + name : "Season " + seasonNumber;
    }
}
