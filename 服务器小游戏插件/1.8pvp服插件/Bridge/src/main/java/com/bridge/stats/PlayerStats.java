package com.bridge.stats;

import org.bukkit.configuration.ConfigurationSection;

import java.util.UUID;

/**
 * 单个玩家的战绩。
 */
public class PlayerStats {

    private final UUID uuid;
    private String name;
    private int wins;
    private int losses;
    private int goals;
    private int kills;
    private int deaths;
    private int matches;

    public PlayerStats(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public UUID getUuid() {
        return uuid;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (name != null && !name.isEmpty()) {
            this.name = name;
        }
    }

    public int getWins() {
        return wins;
    }

    public int getLosses() {
        return losses;
    }

    public int getGoals() {
        return goals;
    }

    public int getMatches() {
        return matches;
    }

    public int getKills() {
        return kills;
    }

    public int getDeaths() {
        return deaths;
    }

    public void addWin() {
        wins++;
        matches++;
    }

    public void addLoss() {
        losses++;
        matches++;
    }

    public void addGoal() {
        goals++;
    }

    public void addKill() {
        kills++;
    }

    public void addDeath() {
        deaths++;
    }

    public void reset() {
        wins = 0;
        losses = 0;
        goals = 0;
        kills = 0;
        deaths = 0;
        matches = 0;
    }

    public double getWinRate() {
        return matches == 0 ? 0.0D : (wins * 100.0D / matches);
    }

    public void write(ConfigurationSection section) {
        section.set("name", name);
        section.set("wins", wins);
        section.set("losses", losses);
        section.set("goals", goals);
        section.set("kills", kills);
        section.set("deaths", deaths);
        section.set("matches", matches);
    }

    public static PlayerStats read(UUID uuid, ConfigurationSection section) {
        PlayerStats stats = new PlayerStats(uuid, section.getString("name", "未知"));
        stats.wins = section.getInt("wins", 0);
        stats.losses = section.getInt("losses", 0);
        stats.goals = section.getInt("goals", 0);
        stats.kills = section.getInt("kills", 0);
        stats.deaths = section.getInt("deaths", 0);
        stats.matches = section.getInt("matches", 0);
        return stats;
    }
}
