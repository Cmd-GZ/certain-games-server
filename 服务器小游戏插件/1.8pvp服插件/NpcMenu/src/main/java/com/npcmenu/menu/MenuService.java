package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.MenuData;
import com.npcmenu.data.MenuItemData;
import com.npcmenu.data.NpcData;
import com.npcmenu.npc.ActionRunner;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 菜单的存取、打开与点击处理。
 */
public class MenuService implements Listener {

    private final NpcMenuPlugin plugin;
    private final Map<String, MenuData> menus = new LinkedHashMap<String, MenuData>();

    public MenuService(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        menus.clear();
        for (MenuData menu : plugin.getStorage().loadMenus()) {
            menus.put(menu.id, menu);
        }
        plugin.debug("已加载 " + menus.size() + " 个菜单");
    }

    public void save() {
        plugin.getStorage().saveMenus();
    }

    public Collection<MenuData> all() {
        return menus.values();
    }

    public MenuData get(String id) {
        if (id == null) {
            return null;
        }
        MenuData direct = menus.get(id);
        if (direct != null) {
            return direct;
        }
        for (MenuData menu : menus.values()) {
            if (menu.id.equalsIgnoreCase(id)) {
                return menu;
            }
        }
        return null;
    }

    public boolean exists(String id) {
        return get(id) != null;
    }

    public MenuData create(String id) {
        MenuData menu = new MenuData(id);
        menu.title = "&8" + id;
        menus.put(menu.id, menu);
        save();
        return menu;
    }

    public void delete(String id) {
        MenuData removed = menus.remove(id);
        if (removed == null) {
            for (String key : new java.util.ArrayList<String>(menus.keySet())) {
                if (key.equalsIgnoreCase(id)) {
                    menus.remove(key);
                }
            }
        }
        for (NpcData npc : plugin.getNpcManager().all()) {
            if (npc.menu != null && npc.menu.equalsIgnoreCase(id)) {
                npc.menu = "";
                plugin.getNpcManager().changed(npc);
            }
        }
        save();
    }

    // ---------------------------------------------------------------- 打开

    public void open(Player player, String menuId, NpcData npc) {
        MenuData menu = get(menuId);
        if (menu == null) {
            plugin.getMsg().send(player, "menu-not-found", "id", String.valueOf(menuId));
            return;
        }
        open(player, menu, npc);
    }

    public void open(Player player, MenuData menu, NpcData npc) {
        if (player == null || !player.isOnline() || menu == null) {
            return;
        }
        if (menu.permission != null && !menu.permission.isEmpty() && !player.hasPermission(menu.permission)) {
            plugin.getMsg().send(player, "menu-no-permission");
            return;
        }
        menu.normalize();
        MenuHolder holder = new MenuHolder(menu.id, npc == null ? null : npc.key());
        Inventory inventory = Bukkit.createInventory(holder, menu.size, Text.color(menu.title));
        holder.setInventory(inventory);
        for (MenuItemData item : menu.items.values()) {
            inventory.setItem(item.slot, Items.build(item, null));
        }
        player.openInventory(inventory);
    }

    // ---------------------------------------------------------------- 点击

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MenuHolder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        MenuHolder holder = (MenuHolder) event.getInventory().getHolder();
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getInventory().getSize()) {
            return;
        }
        MenuData menu = get(holder.getMenuId());
        if (menu == null) {
            player.closeInventory();
            return;
        }
        MenuItemData item = menu.get(slot);
        if (item == null) {
            return;
        }
        handleItem(player, holder, item);
    }

    /** 执行一个菜单道具。 */
    public void handleItem(Player player, MenuHolder holder, MenuItemData item) {
        if (item == null || player == null) {
            return;
        }
        if (item.permission != null && !item.permission.isEmpty() && !player.hasPermission(item.permission)) {
            plugin.getMsg().send(player, "menu-no-permission");
            return;
        }
        NpcData npc = holder == null ? null : plugin.getNpcManager().byKey(holder.getNpcKey());
        Map<String, String> placeholders = plugin.getNpcManager().placeholders(player, npc);
        ActionRunner.run(plugin, player, item.commands, placeholders);
        if (item.sound != null && !item.sound.isEmpty()) {
            ActionRunner.playSound(player, item.sound);
        }
        if (item.close) {
            player.closeInventory();
        }
    }

    /** 给指令 / 编辑器用：预览某个菜单。 */
    public List<String> itemSummary(MenuData menu) {
        List<String> lines = new java.util.ArrayList<String>();
        for (MenuItemData item : menu.items.values()) {
            lines.add("&7#" + item.slot + " &f" + item.shortMaterial() + " &7-> &f"
                    + (item.commands.isEmpty() ? "无动作" : item.commands.get(0)));
        }
        return lines;
    }

    /** 界面上用的“点击类型是否左键”。 */
    public static boolean isLeft(ClickType type) {
        return type == ClickType.LEFT || type == ClickType.SHIFT_LEFT;
    }

    public static boolean isRight(ClickType type) {
        return type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT;
    }
}
