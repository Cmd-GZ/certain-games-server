package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.NpcData;
import com.npcmenu.npc.Skin;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 单个 NPC 的编辑界面。
 */
public class NpcEditGui extends Gui {

    private final NpcData npc;

    public NpcEditGui(NpcMenuPlugin plugin, Player player, NpcData npc) {
        super(plugin, player, 54, "&8编辑 NPC: " + npc.id);
        this.npc = npc;
        render();
    }

    private void render() {
        for (int i = 0; i < 54; i++) {
            clear(i);
        }
        set(4, head());
        set(10, Items.icon(Material.NAME_TAG, "&e名字",
                Arrays.asList("&7当前: &f" + npc.name, " ", "&a左键 &7修改显示名")));
        set(11, skinItem());
        set(12, Items.icon(Material.PAPER, "&e打开的菜单",
                Arrays.asList("&7当前: &f" + (npc.menu.isEmpty() ? "未绑定" : npc.menu), " ",
                        "&a左键 &7输入菜单 id", "&c右键 &7取消绑定")));
        set(13, Items.icon(Material.COMMAND_MINECART, "&e右键（点击 NPC）指令",
                loreList(npc.commands, "&a左键 &7编辑指令列表")));
        set(14, Items.icon(Material.DIAMOND_SWORD, "&e左键（左键 NPC）指令",
                loreList(npc.leftCommands, "&a左键 &7编辑指令列表")));
        set(15, Items.icon(Material.ARMOR_STAND, "&e全息文字",
                loreList(npc.hologram, "&a左键 &7编辑全息行")));
        set(16, Items.icon(Material.BOOK, "&e权限",
                Arrays.asList("&7当前: &f" + (npc.permission.isEmpty() ? "无" : npc.permission), " ",
                        "&a左键 &7输入权限节点（留空取消）")));
        set(19, Items.icon(Material.WATCH, "&e点击冷却",
                Arrays.asList("&7当前: &f" + (npc.cooldown <= 0 ? "无" : Text.format(npc.cooldown / 1000.0D) + " 秒"),
                        " ", "&a左键 &7输入冷却秒数（0 关闭）")));
        set(21, Items.icon(Material.COMPASS, "&e位置",
                Arrays.asList("&7世界: &f" + npc.world,
                        "&7坐标: &f" + Math.round(npc.x) + ", " + Math.round(npc.y) + ", " + Math.round(npc.z),
                        "&7朝向: &f" + Math.round(npc.yaw) + " / " + Math.round(npc.pitch), " ",
                        "&a左键 &7移动到你当前位置")));
        set(23, Items.icon(Material.EYE_OF_ENDER, "&e视线跟随",
                Arrays.asList("&7当前: &f" + (npc.lookClose ? "开启" : "关闭"), " ",
                        "&a左键 &7切换")));
        set(31, Items.icon(Material.EMERALD, "&a完成", Arrays.asList("&7保存并返回列表")));
        set(45, Items.icon(Material.ARROW, "&7返回列表", null));
        set(49, Items.icon(Material.BARRIER, "&c关闭", null));
        set(52, Items.icon(Material.REDSTONE_BLOCK, "&c删除这个 NPC", Arrays.asList("&7需要再次确认")));
    }

    private ItemStack head() {
        Skin skin = null;
        if (npc.skinValue != null && !npc.skinValue.isEmpty()) {
            skin = new Skin(npc.skinName, npc.skinValue, npc.skinSignature);
        } else if (npc.skinName != null && !npc.skinName.isEmpty()) {
            skin = plugin.getSkinFetcher().cached(npc.skinName);
        }
        return Items.skull(npc.uuid(), npc.profileName(),
                skin == null ? null : skin.value, skin == null ? null : skin.signature,
                "&f" + npc.id, Arrays.asList("&8id: &7" + npc.id, "&8位置: &7" + npc.world));
    }

    private ItemStack skinItem() {
        String value = npc.skinValue;
        String state;
        if (value != null && !value.isEmpty()) {
            state = "手动 textures";
        } else if (npc.skinName != null && !npc.skinName.isEmpty()) {
            state = "正版名 " + npc.skinName + (plugin.getSkinFetcher().cached(npc.skinName) != null ? "（已缓存）" : "（未缓存）");
        } else {
            state = "默认皮肤";
        }
        return Items.icon(Material.SKULL_ITEM, 3, "&e皮肤", Arrays.asList(
                "&7当前: &f" + state, " ",
                "&a左键 &7输入正版玩家名（自动拉取）",
                "&e右键 &7手动输入 textures value",
                "&c中键 &7清除皮肤"));
    }

    private List<String> loreList(List<String> values, String hint) {
        List<String> lore = new ArrayList<String>();
        lore.add("&7共 &f" + values.size() + " &7项:");
        int shown = 0;
        for (String value : values) {
            if (shown++ >= 8) {
                lore.add("&8...");
                break;
            }
            lore.add("&8- &7" + Text.cut(value, 36));
        }
        if (values.isEmpty()) {
            lore.add("&8（空）");
        }
        lore.add(" ");
        lore.add(hint);
        return lore;
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        switch (slot) {
            case 10:
                ask("新的名字（支持 & 颜色代码）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        npc.name = input;
                        changed();
                        if (npc.nameTrimmed()) {
                            plugin.getMsg().send(player, "npc-name-too-long");
                        }
                        reopen();
                    }
                });
                break;
            case 11:
                if (type == ClickType.MIDDLE) {
                    npc.skinName = "";
                    npc.skinValue = "";
                    npc.skinSignature = "";
                    changed();
                    plugin.getMsg().send(player, "skin-cleared");
                    reopen();
                } else if (type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT) {
                    ask("textures value（可写成 value|signature）", new Consumer<String>() {
                        @Override
                        public void accept(String input) {
                            int split = input.indexOf('|');
                            if (split >= 0) {
                                npc.skinValue = input.substring(0, split);
                                npc.skinSignature = input.substring(split + 1);
                            } else {
                                npc.skinValue = input;
                                npc.skinSignature = "";
                            }
                            npc.skinName = "";
                            changed();
                            plugin.getMsg().send(player, "skin-set", "id", npc.id);
                            reopen();
                        }
                    });
                } else {
                    ask("正版玩家名", new Consumer<String>() {
                        @Override
                        public void accept(String input) {
                            fetchSkin(input.trim());
                        }
                    });
                }
                break;
            case 12:
                if (type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT) {
                    npc.menu = "";
                    changed();
                    plugin.getMsg().send(player, "menu-unbound", "id", npc.id);
                    reopen();
                } else {
                    ask("菜单 id（留空取消绑定）", new Consumer<String>() {
                        @Override
                        public void accept(String input) {
                            String id = input.trim();
                            if (id.isEmpty()) {
                                npc.menu = "";
                                plugin.getMsg().send(player, "menu-unbound", "id", npc.id);
                            } else if (plugin.getMenuService().exists(id)) {
                                npc.menu = plugin.getMenuService().get(id).id;
                                plugin.getMsg().send(player, "menu-bound", "id", npc.id, "menu", npc.menu);
                            } else {
                                plugin.getMsg().send(player, "menu-not-found", "id", id);
                            }
                            changed();
                            reopen();
                        }
                    });
                }
                break;
            case 13:
                editList("右键指令 - " + npc.id, npc.commands, new Consumer<List<String>>() {
                    @Override
                    public void accept(List<String> value) {
                        npc.commands = value;
                        changed();
                    }
                });
                break;
            case 14:
                editList("左键指令 - " + npc.id, npc.leftCommands, new Consumer<List<String>>() {
                    @Override
                    public void accept(List<String> value) {
                        npc.leftCommands = value;
                        changed();
                    }
                });
                break;
            case 15:
                editList("全息文字 - " + npc.id, npc.hologram, new Consumer<List<String>>() {
                    @Override
                    public void accept(List<String> value) {
                        npc.hologram = value;
                        changed();
                    }
                });
                break;
            case 16:
                ask("权限节点（留空取消）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        npc.permission = input.trim();
                        changed();
                        reopen();
                    }
                });
                break;
            case 19:
                ask("点击冷却秒数（0 关闭）", new Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        double seconds = Text.toDouble(input, -1);
                        if (seconds < 0) {
                            plugin.getMsg().send(player, "invalid-number");
                        } else {
                            npc.cooldown = (long) (seconds * 1000);
                            changed();
                        }
                        reopen();
                    }
                });
                break;
            case 21:
                npc.setLocation(player.getLocation());
                changed();
                plugin.getMsg().send(player, "npc-moved", "id", npc.id);
                reopen();
                break;
            case 23:
                npc.lookClose = !npc.lookClose;
                changed();
                reopen();
                break;
            case 31:
                plugin.getNpcManager().save();
                plugin.getMsg().send(player, "saved");
                switchTo(new NpcListGui(plugin, player, 0));
                break;
            case 45:
                switchTo(new NpcListGui(plugin, player, 0));
                break;
            case 49:
                player.closeInventory();
                break;
            case 52:
                new ConfirmGui(plugin, player, "&c删除 NPC &f" + npc.id, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        plugin.getNpcManager().delete(npc);
                        plugin.getMsg().send(player, "npc-deleted", "id", npc.id);
                        switchTo(new NpcListGui(plugin, player, 0));
                    }
                }, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        reopen();
                    }
                }).open();
                break;
            default:
                break;
        }
    }

    private void fetchSkin(final String name) {
        if (name.isEmpty()) {
            return;
        }
        plugin.getMsg().send(player, "skin-fetching", "name", name);
        player.closeInventory();
        plugin.getSkinFetcher().fetch(name, false, new Consumer<Skin>() {
            @Override
            public void accept(Skin skin) {
                if (skin == null || !skin.isComplete()) {
                    plugin.getMsg().send(player, "skin-failed", "name", name);
                } else {
                    npc.skinName = skin.name;
                    npc.skinValue = skin.value;
                    npc.skinSignature = skin.signature;
                    changed();
                    plugin.getMsg().send(player, "skin-fetched", "id", npc.id, "name", skin.name);
                }
                reopen();
            }
        });
    }

    private void editList(String title, List<String> values, final Consumer<List<String>> onSave) {
        switchTo(new StringListGui(plugin, player, "&8" + title, new ArrayList<String>(values),
                "新增一行内容", new Consumer<List<String>>() {
            @Override
            public void accept(List<String> value) {
                onSave.accept(value);
            }
        }, new Supplier<Gui>() {
            @Override
            public Gui get() {
                return new NpcEditGui(plugin, player, npc);
            }
        }));
    }

    private void ask(String prompt, Consumer<String> consumer) {
        plugin.getChatInput().ask(player, prompt, consumer);
    }

    private void changed() {
        plugin.getNpcManager().changed(npc);
    }

    private void reopen() {
        switchTo(new NpcEditGui(plugin, player, npc));
    }
}
