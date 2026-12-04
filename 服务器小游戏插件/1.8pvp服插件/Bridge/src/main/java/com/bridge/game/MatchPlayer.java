package com.bridge.game;

import com.bridge.model.GameTeam;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * 一场比赛中的玩家。
 */
public class MatchPlayer {

    private final UUID uuid;
    private final String name;
    private GameTeam team;
    private boolean online = true;
    private int offlineTicks;
    private boolean connectedBefore;

    public MatchPlayer(Player player, GameTeam team) {
        this.uuid = player.getUniqueId();
        this.name = player.getName();
        this.team = team;
    }

    public UUID getUuid() {
        return uuid;
    }

    public String getName() {
        return name;
    }

    public GameTeam getTeam() {
        return team;
    }

    public void setTeam(GameTeam team) {
        this.team = team;
    }

    public boolean isOnline() {
        Player player = player();
        return player != null && player.isOnline();
    }

    public Player player() {
        return Bukkit.getPlayer(uuid);
    }

    public boolean isOfflineGrace() {
        return !online;
    }

    public void setOnline(boolean online) {
        this.online = online;
        if (online) {
            this.offlineTicks = 0;
            this.connectedBefore = true;
        }
    }

    public int getOfflineTicks() {
        return offlineTicks;
    }

    public void setOfflineTicks(int offlineTicks) {
        this.offlineTicks = offlineTicks;
    }

    public void decrementOfflineTicks() {
        if (offlineTicks > 0) {
            offlineTicks--;
        }
    }

    public boolean isConnectedBefore() {
        return connectedBefore;
    }

    public void setConnectedBefore(boolean connectedBefore) {
        this.connectedBefore = connectedBefore;
    }

    /** 在线时安全地拿玩家，否则 null。 */
    public Player onlinePlayer() {
        Player player = player();
        return player != null && player.isOnline() ? player : null;
    }
}
