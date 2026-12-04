package com.bridge.game;

import com.bridge.BridgePlugin;
import com.bridge.util.Items;
import com.bridge.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * 战桥等待厅的快捷栏道具：准备 / 选择队伍 / 快速开始(OP) / 退出床。
 * <p>
 * 进入场地等待时发一套；开始倒计时后收回；退出比赛或回到大厅时清空。
 */
public final class WaitingItems {

    public static final int SLOT_READY = 0;
    public static final int SLOT_TEAM = 1;
    public static final int SLOT_START = 7;
    public static final int SLOT_LEAVE = 8;

    public static final String NAME_READY = "准备";
    public static final String NAME_READIED = "已准备";
    public static final String NAME_TEAM = "选择队伍";
    public static final String NAME_START = "快速开始";
    public static final String NAME_LEAVE = "退出床";

    private WaitingItems() {
    }

    /** 重发等待厅道具（会清空背包与盔甲）。 */
    public static void give(BridgePlugin plugin, Player player, boolean ready) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        player.getInventory().setItem(SLOT_READY, ready
                ? dye("&e&l已准备", "&7点击取消准备")
                : dye("&a&l准备", "&7全员准备后开始倒计时"));
        player.getInventory().setItem(SLOT_TEAM, Items.make(Material.WOOL, "&e&l选择队伍",
                "&7点击打开选边菜单", "&7开局后会自动平衡人数"));
        if (plugin != null && player.hasPermission("bridge.admin")) {
            player.getInventory().setItem(SLOT_START, Items.make(Material.EMERALD, "&c&l快速开始",
                    "&7管理员：立即开始倒计时"));
        }
        player.getInventory().setItem(SLOT_LEAVE, Items.make(Material.BED, "&c&l退出床",
                "&7点击离开战桥等待大厅"));
        player.updateInventory();
    }

    /** 1.8 没有 LIME_DYE 常量，用 INK_SACK(data 10 = 黄绿色染料) 拼一个“准备”道具。 */
    private static ItemStack dye(String name, String... lore) {
        ItemStack stack = new ItemStack(Material.INK_SACK, 1, (short) 10);
        return Items.make(stack, name, lore);
    }

    /** 物品的纯文本名字(已去掉颜色)。 */
    public static String nameOf(ItemStack stack) {
        String name = Items.name(stack);
        return name == null ? null : Text.strip(name);
    }

    /** 是否是等待厅道具（按名字判断，避免和菜单物品混淆）。 */
    public static boolean isWaitingItem(ItemStack stack) {
        String name = nameOf(stack);
        return NAME_READY.equals(name) || NAME_READIED.equals(name) || NAME_TEAM.equals(name)
                || NAME_START.equals(name) || NAME_LEAVE.equals(name);
    }
}
