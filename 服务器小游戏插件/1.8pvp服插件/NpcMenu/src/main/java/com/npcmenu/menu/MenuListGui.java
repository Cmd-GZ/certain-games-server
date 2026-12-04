package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.MenuData;
import com.npcmenu.data.MenuItemData;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 菜单列表界面。
 */
public class MenuListGui extends Gui {

    private static final int PAGE_SIZE = 45;

    private int page;

    public MenuListGui(NpcMenuPlugin plugin, Player player, int page) {
        super(plugin, player, 54, "&8菜单列表");
        this.page = page;
        render();
    }

    private void render() {
        for (int i = 0; i < 54; i++) {
            clear(i);
        }
        List<MenuData> menus = new ArrayList<MenuData>(plugin.getMenuService().all());
        int pages = Math.max(1, (menus.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= pages) {
            page = pages - 1;
        }
        if (page < 0) {
            page = 0;
        }
        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = start + i;
            if (index >= menus.size()) {
                continue;
            }
            MenuData menu = menus.get(index);
            List<String> lore = new ArrayList<String>();
            lore.add("&7id: &f" + menu.id);
            lore.add("&7大小: &f" + menu.size);
            lore.add("&7道具: &f" + menu.items.size() + " 个");
            lore.add("&7权限: &f" + (menu.permission.isEmpty() ? "无" : menu.permission));
            lore.add(" ");
            lore.add("&a左键 &7编辑");
            lore.add("&e中键 &7预览打开");
            lore.add("&c右键 &7删除");
            set(i, Items.icon(Material.PAPER, "&f" + menu.id, lore));
        }
        set(45, page > 0 ? Items.icon(Material.ARROW, "&7上一页") : Items.icon(Material.STAINED_GLASS_PANE, 15, " ", null));
        set(46, Items.icon(Material.EMERALD, "&a新建菜单", Arrays.asList("&7点击后在聊天框输入菜单 id")));
        set(49, Items.icon(Material.BARRIER, "&c关闭", null));
        set(51, Items.icon(Material.BOOK, (menus.isEmpty() ? "&e还没有菜单" : "&e共 " + menus.size() + " 个菜单"),
                Arrays.asList("&7第 " + (page + 1) + "/" + pages + " 页", " ", "&7菜单可通过 &f/menu open <id> &7打开")));
        set(53, page + 1 < pages ? Items.icon(Material.ARROW, "&7下一页") : Items.icon(Material.STAINED_GLASS_PANE, 15, " ", null));
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        if (slot >= 0 && slot < PAGE_SIZE) {
            List<MenuData> menus = new ArrayList<MenuData>(plugin.getMenuService().all());
            int index = page * PAGE_SIZE + slot;
            if (index >= menus.size()) {
                return;
            }
            final MenuData menu = menus.get(index);
            if (type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT) {
                new ConfirmGui(plugin, player, "&c删除菜单 &f" + menu.id, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        plugin.getMenuService().delete(menu.id);
                        plugin.getMsg().send(player, "menu-deleted", "id", menu.id);
                        switchTo(new MenuListGui(plugin, player, page));
                    }
                }, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        switchTo(new MenuListGui(plugin, player, page));
                    }
                }).open();
            } else if (type == ClickType.MIDDLE) {
                plugin.getMenuService().open(player, menu, null);
            } else {
                switchTo(new MenuEditGui(plugin, player, menu));
            }
            return;
        }
        if (slot == 45 && page > 0) {
            switchTo(new MenuListGui(plugin, player, page - 1));
        } else if (slot == 53) {
            switchTo(new MenuListGui(plugin, player, page + 1));
        } else if (slot == 46) {
            plugin.getChatInput().ask(player, "新菜单 id（字母/数字/下划线）", s -> {
                String id = s.trim();
                if (Text.validId(id) == null) {
                    plugin.getMsg().send(player, "invalid-id");
                } else if (plugin.getMenuService().exists(id)) {
                    plugin.getMsg().send(player, "menu-exists", "id", id);
                } else {
                    MenuData menu = plugin.getMenuService().create(id);
                    plugin.getMsg().send(player, "menu-created", "id", menu.id);
                    switchTo(new MenuEditGui(plugin, player, menu));
                    return;
                }
                switchTo(new MenuListGui(plugin, player, page));
            });
        } else if (slot == 49) {
            player.closeInventory();
        }
    }
}
