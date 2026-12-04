package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.MenuData;
import com.npcmenu.data.MenuItemData;
import com.npcmenu.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.Arrays;

/**
 * 菜单道具格子编辑器。
 */
public class MenuItemsGui extends Gui {

    private final MenuData menu;

    public MenuItemsGui(NpcMenuPlugin plugin, Player player, MenuData menu) {
        super(plugin, player, menu.size <= 45 ? menu.size + 9 : 54, "&8菜单道具: " + menu.id);
        this.menu = menu;
        render();
    }

    private int controlRow() {
        return menu.size <= 45 ? menu.size : -1;
    }

    private void render() {
        menu.normalize();
        for (int i = 0; i < getInventory().getSize(); i++) {
            clear(i);
        }
        for (MenuItemData item : menu.items.values()) {
            if (item.slot < 0 || item.slot >= menu.size) {
                continue;
            }
            set(item.slot, Items.build(item, Arrays.asList(" ",
                    "&a左键 &7编辑这个道具",
                    "&c右键 &7删除",
                    "&7指令: &f" + (item.commands.isEmpty() ? "无" : item.commands.get(0)))));
        }
        int row = controlRow();
        if (row >= 0) {
            set(row, Items.icon(Material.ARROW, "&7返回菜单属性", null));
            set(row + 4, Items.icon(Material.BARRIER, "&c关闭", null));
            set(row + 8, Items.icon(Material.BOOK, "&e操作说明",
                    Arrays.asList("&7右键空格子 &f新建道具", "&7左键已有道具 &f编辑", "&7右键已有道具 &f删除")));
        }
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        if (slot >= 0 && slot < menu.size) {
            MenuItemData item = menu.get(slot);
            if (item == null) {
                if (isRight(type)) {
                    MenuItemData created = new MenuItemData(slot);
                    created.material = "STONE";
                    created.name = "&f新道具";
                    menu.put(created);
                    save();
                    switchTo(new MenuItemEditGui(plugin, player, menu, created));
                }
                return;
            }
            if (isRight(type)) {
                menu.remove(slot);
                save();
                plugin.getMsg().send(player, "item-removed", "slot", String.valueOf(slot));
                render();
                open();
            } else {
                switchTo(new MenuItemEditGui(plugin, player, menu, item));
            }
            return;
        }
        int row = controlRow();
        if (row < 0) {
            return;
        }
        if (slot == row) {
            switchTo(new MenuEditGui(plugin, player, menu));
        } else if (slot == row + 4) {
            player.closeInventory();
        }
    }

    private boolean isRight(ClickType type) {
        return type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT;
    }

    private void save() {
        plugin.getMenuService().save();
    }
}
