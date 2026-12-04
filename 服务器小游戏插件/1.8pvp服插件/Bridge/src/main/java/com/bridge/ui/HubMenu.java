package com.bridge.ui;

import com.bridge.BridgePlugin;
import com.bridge.model.Format;
import com.bridge.model.GameTeam;
import com.bridge.util.Items;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * 大厅菜单：选择模式 / 选择队伍。
 */
public class HubMenu {

    public enum Type {
        MODES, TEAMS
    }

    public static class Holder implements InventoryHolder {
        private final Type type;

        public Holder(Type type) {
            this.type = type;
        }

        public Type getType() {
            return type;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final BridgePlugin plugin;

    public HubMenu(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    public void open(Player player) {
        int size = 27;
        Inventory inventory = Bukkit.createInventory(new Holder(Type.MODES), size,
                com.bridge.util.Text.color("&8战桥 &7- &f选择模式"));
        Format[] formats = Format.values();
        Material[] icons = {Material.IRON_SWORD, Material.GOLD_SWORD, Material.DIAMOND_SWORD};
        for (int i = 0; i < formats.length; i++) {
            Format format = formats[i];
            int slot = 10 + i * 2;
            int waiting = plugin.games().queueCount(format) + plugin.games().waitingCount(format);
            inventory.setItem(slot, Items.make(icons[i],
                    "&b&l" + format.display(),
                    "&7赛制: &f" + format.id() + " &7(" + format.maxPlayers() + " 人)",
                    "&7目标: &f先得 " + plugin.config().pointsToWin + " 分",
                    "&7限时: &f" + (plugin.config().limitSeconds / 60) + " 分钟",
                    "",
                    "&e当前人数: &a" + waiting + "&7/&f" + format.maxPlayers(),
                    "&a点击进入场地等待"));
        }
        inventory.setItem(22, Items.make(Material.PAPER, "&e玩法简介",
                "&7从自己的基地出发，搭桥到对面基地的传送门。",
                "&7进入对面传送门即可得分，先到目标分数获胜。",
                "&7场地内可以自由建造，基地/传送门/保护区不能放方块。",
                "&7走进自家传送门会回到自家出生点。",
                "",
                "&b&l队伍: &c红队 &7- &9蓝队"));
        int live = plugin.spectateMenu().activeMatches().size();
        inventory.setItem(24, Items.make(Material.EYE_OF_ENDER, "&b&l观战",
                "&7观看正在进行的对局",
                "&7不参加比赛，只以旁观视角观看",
                "",
                "&7当前可观看: &a" + live + " &7场",
                "&a点击选择对局"));
        inventory.setItem(26, Items.make(Material.BARRIER, "&c关闭"));
        player.openInventory(inventory);
    }

    public void openTeams(Player player) {
        Inventory inventory = Bukkit.createInventory(new Holder(Type.TEAMS), 27,
                com.bridge.util.Text.color("&8战桥 &7- &f选择队伍"));
        inventory.setItem(11, Items.make(GameTeam.RED.wool(1), "&c&l红队",
                "&7想把你自己分到红队",
                "",
                "&e当前选择: &f" + teamName(player)));
        inventory.setItem(15, Items.make(GameTeam.BLUE.wool(1), "&9&l蓝队",
                "&7想把你自己分到蓝队",
                "",
                "&e当前选择: &f" + teamName(player)));
        inventory.setItem(22, Items.make(Material.PAPER, "&7说明",
                "&7队伍只是意向，开局时会自动平衡人数。"));
        player.openInventory(inventory);
    }

    public void openStats(Player player) {
        player.performCommand("bridge stats");
    }

    private String teamName(Player player) {
        GameTeam team = plugin.games().preferredTeam(player);
        return team == null ? "&7未选择" : team.colored();
    }

    public void click(Player player, Holder holder, int slot, boolean shift) {
        if (holder.getType() == Type.MODES) {
            Format format = null;
            if (slot == 10) {
                format = Format.SOLO;
            } else if (slot == 12) {
                format = Format.DUO;
            } else if (slot == 14) {
                format = Format.QUAD;
            }
            if (format != null) {
                player.closeInventory();
                plugin.games().joinQueue(player, format);
            } else if (slot == 24) {
                player.closeInventory();
                plugin.spectateMenu().open(player);
            } else if (slot == 26) {
                player.closeInventory();
            }
            return;
        }
        if (holder.getType() == Type.TEAMS) {
            if (slot == 11) {
                plugin.games().setPreferredTeam(player, GameTeam.RED);
                player.closeInventory();
            } else if (slot == 15) {
                plugin.games().setPreferredTeam(player, GameTeam.BLUE);
                player.closeInventory();
            }
        }
    }
}
