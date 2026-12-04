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

/**
 * /npc gui 的 NPC 列表，支持翻页、创建、删除、传送、编辑。
 */
public class NpcListGui extends Gui {

    public static final int PAGE_SIZE = 45;

    private int page;

    public NpcListGui(NpcMenuPlugin plugin, Player player, int page) {
        super(plugin, player, 54, "&8NPC 列表");
        this.page = page;
        render();
    }

    private void render() {
        for (int i = 0; i < 54; i++) {
            clear(i);
        }
        List<NpcData> all = new ArrayList<NpcData>(plugin.getNpcManager().all());
        int pages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= pages) {
            page = pages - 1;
        }
        if (page < 0) {
            page = 0;
        }
        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE && start + i < all.size(); i++) {
            set(i, head(all.get(start + i)));
        }
        if (page > 0) {
            set(45, Items.icon(Material.ARROW, "&a上一页", Arrays.asList("&7第 " + page + " 页")));
        }
        set(46, Items.icon(Material.NETHER_STAR, "&a在当前位置创建 NPC",
                Arrays.asList("&7左键输入 id 并创建", "&7会以你当前的位置和朝向生成")));
        set(48, Items.icon(Material.BOOK, "&e重载插件", Arrays.asList("&7重新读取配置、NPC 和菜单")));
        set(49, Items.icon(Material.BARRIER, "&c关闭", null));
        set(51, Items.icon(Material.PAPER, "&7共 " + all.size() + " 个 NPC",
                Arrays.asList("&7第 " + (page + 1) + " / " + pages + " 页")));
        if (page + 1 < pages) {
            set(53, Items.icon(Material.ARROW, "&a下一页", Arrays.asList("&7第 " + (page + 2) + " 页")));
        }
    }

    private ItemStack head(NpcData npc) {
        Skin skin = null;
        if (npc.skinValue != null && !npc.skinValue.isEmpty()) {
            skin = new Skin(npc.skinName, npc.skinValue, npc.skinSignature);
        } else if (npc.skinName != null && !npc.skinName.isEmpty()) {
            skin = plugin.getSkinFetcher().cached(npc.skinName);
        }
        List<String> lore = new ArrayList<String>();
        lore.add("&8id: &7" + npc.id);
        lore.add("&8世界: &7" + npc.world);
        lore.add("&8坐标: &7" + Math.round(npc.x) + ", " + Math.round(npc.y) + ", " + Math.round(npc.z));
        lore.add("&8菜单: &7" + (npc.menu.isEmpty() ? "未绑定" : npc.menu));
        lore.add("&8右键指令: &7" + npc.commands.size() + " 条");
        lore.add("&8左键指令: &7" + npc.leftCommands.size() + " 条");
        lore.add("&8全息: &7" + npc.hologram.size() + " 行");
        lore.add(" ");
        lore.add("&a左键 &7编辑");
        lore.add("&e中键 &7传送到 NPC");
        lore.add("&c右键 &7删除");
        return Items.skull(npc.uuid(), npc.profileName(),
                skin == null ? null : skin.value, skin == null ? null : skin.signature,
                Text.color("&f" + npc.id + " &8- &7" + npc.name), lore);
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        List<NpcData> all = new ArrayList<NpcData>(plugin.getNpcManager().all());
        int start = page * PAGE_SIZE;
        if (slot < PAGE_SIZE) {
            int index = start + slot;
            if (index >= all.size()) {
                return;
            }
            final NpcData npc = all.get(index);
            if (type == ClickType.MIDDLE) {
                org.bukkit.Location location = npc.toLocation();
                if (location == null) {
                    plugin.getMsg().send(player, "npc-not-found", "id", npc.id);
                    return;
                }
                player.closeInventory();
                player.teleport(location);
                plugin.getMsg().send(player, "npc-teleported", "id", npc.id);
            } else if (type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT) {
                new ConfirmGui(plugin, player, "&c删除 NPC &f" + npc.id, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        plugin.getNpcManager().delete(npc);
                        plugin.getMsg().send(player, "npc-deleted", "id", npc.id);
                        switchTo(new NpcListGui(plugin, player, page));
                    }
                }, new ConfirmGui.Action() {
                    @Override
                    public void run() {
                        switchTo(new NpcListGui(plugin, player, page));
                    }
                }).open();
            } else {
                new NpcEditGui(plugin, player, npc).open();
            }
            return;
        }
        switch (slot) {
            case 45:
                if (page > 0) {
                    switchTo(new NpcListGui(plugin, player, page - 1));
                }
                break;
            case 46:
                player.closeInventory();
                plugin.getChatInput().ask(player, "新 NPC 的 id（字母数字下划线）", new java.util.function.Consumer<String>() {
                    @Override
                    public void accept(String input) {
                        createNpc(input);
                    }
                });
                break;
            case 48:
                plugin.reloadAll();
                plugin.getMsg().send(player, "reloaded");
                switchTo(new NpcListGui(plugin, player, 0));
                break;
            case 49:
                player.closeInventory();
                break;
            case 53:
                switchTo(new NpcListGui(plugin, player, page + 1));
                break;
            default:
                break;
        }
    }

    private void createNpc(String input) {
        String id = Text.validId(input == null ? null : input.trim());
        if (id == null) {
            plugin.getMsg().send(player, "invalid-id");
            return;
        }
        if (plugin.getNpcManager().exists(id)) {
            plugin.getMsg().send(player, "npc-exists", "id", id);
            return;
        }
        plugin.getNpcManager().create(id, player.getLocation());
        plugin.getMsg().send(player, "npc-created", "id", id);
        switchTo(new NpcListGui(plugin, player, 0));
    }
}
