package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.MenuData;
import com.npcmenu.data.MenuItemData;
import com.npcmenu.npc.ActionRunner;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 单个菜单道具的编辑界面。
 */
public class MenuItemEditGui extends Gui {

    private final MenuData menu;
    private final MenuItemData item;

    public MenuItemEditGui(NpcMenuPlugin plugin, Player player, MenuData menu, MenuItemData item) {
        super(plugin, player, 27, "&8道具编辑: 槽位 " + item.slot);
        this.menu = menu;
        this.item = item;
        render();
    }

    private void render() {
        for (int i = 0; i < 27; i++) {
            clear(i);
        }
        set(0, Items.build(item, Arrays.asList(" ", "&8这是最终显示效果")));
        set(10, Items.icon(Material.GRASS, "&e材质",
                Arrays.asList("&7当前: &f" + item.shortMaterial(), " ", "&a左键 &7输入材质（如 STONE 或 WOOL:14）")));
        set(11, Items.icon(Material.NAME_TAG, "&e显示名",
                Arrays.asList("&7当前: &f" + (item.name.isEmpty() ? "无" : Text.strip(Text.color(item.name))), " ",
                        "&a左键 &7修改")));
        set(12, Items.icon(Material.BOOK_AND_QUILL, "&eLore（描述）",
                Arrays.asList("&7当前: &f" + item.lore.size() + " 行", " ", "&a左键 &7编辑描述")));
        set(13, Items.icon(Material.COMMAND_MINECART, "&e点击执行的指令",
                Arrays.asList("&7当前: &f" + item.commands.size() + " 条",
                        item.commands.isEmpty() ? "&8（空）" : "&8- &7" + Text.cut(item.commands.get(0), 32), " ",
                        "&a左键 &7编辑指令")));
        set(14, Items.icon(Material.BOOK, "&e权限",
                Arrays.asList("&7当前: &f" + (item.permission.isEmpty() ? "无" : item.permission), " ",
                        "&a左键 &7输入权限节点（留空取消）")));
        set(15, Items.icon(Material.PAPER, "&e数量",
                Arrays.asList("&7当前: &f" + item.amount, " ", "&a左键 &7输入 1-64")));
        set(16, Items.icon(Material.GLOWSTONE_DUST, "&e发光",
                Arrays.asList("&7当前: &f" + (item.glow ? "开启" : "关闭"), " ", "&a左键 &7切换")));
        set(19, Items.icon(Material.IRON_DOOR, "&e点击后关闭菜单",
                Arrays.asList("&7当前: &f" + (item.close ? "是" : "否"), " ", "&a左键 &7切换")));
        set(20, Items.icon(Material.NOTE_BLOCK, "&e点击音效",
                Arrays.asList("&7当前: &f" + (item.sound.isEmpty() ? "无" : item.sound), " ",
                        "&a左键 &7输入音效名（留空取消）")));
        set(22, Items.icon(Material.EMERALD, "&a保存并返回", null));
        set(24, Items.icon(Material.REDSTONE_BLOCK, "&c删除这个道具", null));
        set(26, Items.icon(Material.BARRIER, "&c关闭", null));
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        switch (slot) {
            case 0:
            case 10:
                ask("材质（如 STONE、WOOL:14、DIAMOND_SWORD）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        Material material = Items.parseMaterial(input);
                        if (material == null) {
                            plugin.getMsg().send(player, "invalid-material", "value", input);
                        } else {
                            item.material = input.trim().toUpperCase();
                            item.data = Items.parseData(input, 0);
                            saved();
                        }
                        reopen();
                    }
                });
                break;
            case 11:
                ask("显示名（支持 & 颜色代码）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        item.name = input;
                        saved();
                        reopen();
                    }
                });
                break;
            case 12:
                switchTo(new StringListGui(plugin, player, "&8Lore - 槽位 " + item.slot,
                        new ArrayList<String>(item.lore), "新增一行 Lore", new Consumer<List<String>>() {
                    @Override
                    public void accept(List<String> value) {
                        item.lore = value;
                        saved();
                    }
                }, new Supplier<Gui>() {
                    @Override
                    public Gui get() {
                        return new MenuItemEditGui(plugin, player, menu, item);
                    }
                }));
                break;
            case 13:
                switchTo(new StringListGui(plugin, player, "&8指令 - 槽位 " + item.slot,
                        new ArrayList<String>(item.commands), "新增一条指令（如 [message] &a你好）",
                        new Consumer<List<String>>() {
                            @Override
                            public void accept(List<String> value) {
                                item.commands = value;
                                saved();
                            }
                        }, new Supplier<Gui>() {
                    @Override
                    public Gui get() {
                        return new MenuItemEditGui(plugin, player, menu, item);
                    }
                }));
                break;
            case 14:
                ask("权限节点（留空取消）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        item.permission = input.trim();
                        saved();
                        reopen();
                    }
                });
                break;
            case 15:
                ask("数量（1-64）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        int amount = Text.toInt(input, -1);
                        if (amount < 1 || amount > 64) {
                            plugin.getMsg().send(player, "invalid-number");
                        } else {
                            item.amount = amount;
                            saved();
                        }
                        reopen();
                    }
                });
                break;
            case 16:
                item.glow = !item.glow;
                saved();
                reopen();
                break;
            case 19:
                item.close = !item.close;
                saved();
                reopen();
                break;
            case 20:
                ask("音效名（如 CLICK、LEVEL_UP，留空取消）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        item.sound = input.trim().toUpperCase();
                        saved();
                        reopen();
                    }
                });
                break;
            case 22:
                saved();
                switchTo(new MenuItemsGui(plugin, player, menu));
                break;
            case 24:
                new ConfirmGui(plugin, player, "&c删除槽位 &f" + item.slot + " &c的道具", new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        menu.remove(item.slot);
                        saved();
                        plugin.getMsg().send(player, "item-removed");
                        switchTo(new MenuItemsGui(plugin, player, menu));
                    }
                }, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        switchTo(new MenuItemEditGui(plugin, player, menu, item));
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
    }

    private void reopen() {
        switchTo(new MenuItemEditGui(plugin, player, menu, item));
    }
}
