package com.deathswap.menu;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashMap;
import java.util.Map;

/** 菜单界面持有者：记录每个槽位对应的动作。 */
public final class MenuHolder implements InventoryHolder {

    public enum Type {
        ROOMS, TEAMS
    }

    private final Type type;
    private final String roomId;
    private final Map<Integer, String> actions = new HashMap<>();
    private Inventory inventory;

    public MenuHolder(Type type, String roomId) {
        this.type = type;
        this.roomId = roomId;
    }

    public Type type() {
        return type;
    }

    public String roomId() {
        return roomId;
    }

    public Map<Integer, String> actions() {
        return actions;
    }

    public void bind(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
