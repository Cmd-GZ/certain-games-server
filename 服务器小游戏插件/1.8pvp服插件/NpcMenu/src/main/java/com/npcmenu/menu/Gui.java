package com.npcmenu.menu;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * 所有自绘界面的基类。GuiListener 会把点击转给 handleClick。
 */
public abstract class Gui implements InventoryHolder {

    protected final com.npcmenu.NpcMenuPlugin plugin;
    protected final Player player;
    protected final Inventory inventory;

    protected Gui(com.npcmenu.NpcMenuPlugin plugin, Player player, int size, String title) {
        this.plugin = plugin;
        this.player = player;
        this.inventory = Bukkit.createInventory(this, size, com.npcmenu.util.Text.color(title));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public Player player() {
        return player;
    }

    public void open() {
        player.openInventory(inventory);
    }

    /** 主线程点击回调，slot 一定是界面上方格子的下标。 */
    public abstract void handleClick(int slot, org.bukkit.event.inventory.ClickType clickType);

    /** 界面被关闭时回调。 */
    public void onClose() {
    }

    protected void set(int slot, ItemStack item) {
        if (slot >= 0 && slot < inventory.getSize()) {
            inventory.setItem(slot, item);
        }
    }

    protected void clear(int slot) {
        if (slot >= 0 && slot < inventory.getSize()) {
            inventory.setItem(slot, null);
        }
    }

    /** 用玻璃板画一圈边框。 */
    protected void border(org.bukkit.Material material, int data) {
        int rows = inventory.getSize() / 9;
        for (int i = 0; i < inventory.getSize(); i++) {
            int row = i / 9;
            int col = i % 9;
            if (row == 0 || row == rows - 1 || col == 0 || col == 8) {
                inventory.setItem(i, com.npcmenu.util.Items.icon(material, data, " ", null));
            }
        }
    }

    /** 打开另一个界面（同一 tick 内切换）。 */
    protected void switchTo(final Gui gui) {
        org.bukkit.Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    gui.open();
                }
            }
        });
    }
}
