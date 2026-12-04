package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.MenuData;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.Arrays;
import java.util.function.Consumer;

/**
 * 菜单属性编辑界面。
 */
public class MenuEditGui extends Gui {

    private final MenuData menu;

    public MenuEditGui(NpcMenuPlugin plugin, Player player, MenuData menu) {
        super(plugin, player, 27, "&8编辑菜单: " + menu.id);
        this.menu = menu;
        render();
    }

    private void render() {
        border(Material.STAINED_GLASS_PANE, 15);
        set(10, Items.icon(Material.NAME_TAG, "&e菜单标题",
                Arrays.asList("&7当前: &f" + Text.strip(Text.color(menu.title)), " ", "&a左键 &7修改标题")));
        set(12, Items.icon(Material.CHEST, "&e界面大小",
                Arrays.asList("&7当前: &f" + menu.size + " 格（" + (menu.size / 9) + " 行）", " ",
                        "&a左键 &7输入行数(1-6)或格子数(9-54)")));
        set(14, Items.icon(Material.BOOK, "&e打开权限",
                Arrays.asList("&7当前: &f" + (menu.permission.isEmpty() ? "无" : menu.permission), " ",
                        "&a左键 &7输入权限节点（留空取消）")));
        set(16, Items.icon(Material.ITEM_FRAME, "&e菜单道具",
                Arrays.asList("&7当前: &f" + menu.items.size() + " 个", " ", "&a左键 &7编辑道具")));
        set(22, Items.icon(Material.ARROW, "&7返回列表", null));
        set(24, Items.icon(Material.REDSTONE_BLOCK, "&c删除菜单", Arrays.asList("&7需要再次确认")));
        set(26, Items.icon(Material.BARRIER, "&c关闭", null));
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        switch (slot) {
            case 10:
                ask("菜单标题（支持 & 颜色代码）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        menu.title = input;
                        saved();
                    }
                });
                break;
            case 12:
                ask("行数(1-6)或格子数(9-54)", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        int value = Text.toInt(input, -1);
                        if (value < 1 || value > 54) {
                            plugin.getMsg().send(player, "invalid-number");
                        } else {
                            menu.size = value <= 6 ? value * 9 : value;
                            menu.normalize();
                            saved();
                            plugin.getMsg().send(player, "menu-size-set", "size", String.valueOf(menu.size));
                        }
                    }
                });
                break;
            case 14:
                ask("权限节点（留空取消）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        menu.permission = input.trim();
                        saved();
                    }
                });
                break;
            case 16:
                switchTo(new MenuItemsGui(plugin, player, menu));
                break;
            case 22:
                switchTo(new MenuListGui(plugin, player, 0));
                break;
            case 24:
                new ConfirmGui(plugin, player, "&c删除菜单 &f" + menu.id, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        plugin.getMenuService().delete(menu.id);
                        plugin.getMsg().send(player, "menu-deleted", "id", menu.id);
                        switchTo(new MenuListGui(plugin, player, 0));
                    }
                }, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        switchTo(new MenuEditGui(plugin, player, menu));
                    }
                }).open();
                break;
            case 26:
                player.closeInventory();
                break;
            default:
                break;
        }
    }

    private void ask(String prompt, Consumer<String> consumer) {
        plugin.getChatInput().ask(player, prompt, consumer);
    }

    private void saved() {
        plugin.getMenuService().save();
        plugin.getMsg().send(player, "saved");
        switchTo(new MenuEditGui(plugin, player, menu));
    }
}
