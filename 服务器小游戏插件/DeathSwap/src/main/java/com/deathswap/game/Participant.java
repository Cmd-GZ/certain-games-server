package com.deathswap.game;

import com.deathswap.map.Island;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/** 一局中的一名参与者。掉线时保留对象（席位保留）。 */
public final class Participant {

    private final UUID uuid;
    private final String name;

    private int teamId;
    private boolean alive = true;
    private boolean online = true;
    private int kills;
    private int deaths;
    private Island island;
    private Location lastLocation;
    private ItemStack[] gameInventory;
    private ItemStack[] gameArmor;
    private ItemStack gameOffhand;

    public Participant(UUID uuid, String name, int teamId) {
        this.uuid = uuid;
        this.name = name;
        this.teamId = teamId;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public int teamId() {
        return teamId;
    }

    public void setTeamId(int teamId) {
        this.teamId = teamId;
    }

    public boolean alive() {
        return alive;
    }

    public void setAlive(boolean alive) {
        this.alive = alive;
    }

    public boolean online() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public int kills() {
        return kills;
    }

    public void addKill() {
        kills++;
    }

    public int deaths() {
        return deaths;
    }

    public void addDeath() {
        deaths++;
    }

    public Island island() {
        return island;
    }

    public void setIsland(Island island) {
        this.island = island;
    }

    public Location lastLocation() {
        return lastLocation;
    }

    public void setLastLocation(Location lastLocation) {
        this.lastLocation = lastLocation;
    }

    public ItemStack[] gameInventory() {
        return gameInventory;
    }

    public void setGameInventory(ItemStack[] gameInventory) {
        this.gameInventory = gameInventory;
    }

    public ItemStack[] gameArmor() {
        return gameArmor;
    }

    public void setGameArmor(ItemStack[] gameArmor) {
        this.gameArmor = gameArmor;
    }

    public ItemStack gameOffhand() {
        return gameOffhand;
    }

    public void setGameOffhand(ItemStack gameOffhand) {
        this.gameOffhand = gameOffhand;
    }
}
