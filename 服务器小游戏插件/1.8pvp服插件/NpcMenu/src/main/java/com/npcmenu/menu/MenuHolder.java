package com.npcmenu.menu;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/**
 * 玩家正在看的“真实菜单”界面持有者。
 */
public class MenuHolder implements InventoryHolder {

    private final String menuId;
    private final String npcKey;
    private Inventory inventory;

    public MenuHolder(String menuId, String npcKey) {
        this.menuId = menuId;
        this.npcKey = npcKey;
    }

    public String getMenuId() {
        return menuId;
    }

    public String getNpcKey() {
        return npcKey;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
