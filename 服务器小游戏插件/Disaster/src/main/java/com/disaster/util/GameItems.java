package com.disaster.util;

import com.hub.util.Chat;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/** 等待室/对局里发给玩家的功能道具（退出床、开始纸、投票纸）。 */
public final class GameItems {

    public static final String LEAVE = "leave";
    public static final String START = "start";
    public static final String VOTE = "vote";

    private GameItems() {
    }

    public static void giveLeaveBed(Player player) {
        player.getInventory().setItem(8, build(Material.RED_BED, LEAVE,
                "&c退出游戏 &7(右键)",
                List.of("&7回到主城")));
    }

    public static void giveStartPaper(Player player) {
        player.getInventory().setItem(4, build(Material.PAPER, START,
                "&a开始游戏 &7(右键)",
                List.of("&7立即开始本场对局")));
    }

    public static void giveVoteItem(Player player) {
        player.getInventory().setItem(6, build(Material.BOOK, VOTE,
                "&e规则投票 &7(右键)",
                List.of("&7为这一局选一条额外规则")));
    }

    public static boolean isLeaveBed(ItemStack item) {
        return EntityTag.isGameItem(item, LEAVE);
    }

    public static boolean isStartPaper(ItemStack item) {
        return EntityTag.isGameItem(item, START);
    }

    public static boolean isVoteItem(ItemStack item) {
        return EntityTag.isGameItem(item, VOTE);
    }

    private static ItemStack build(Material material, String tag, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color(name)));
            meta.lore(lore.stream().map(Chat::color).toList());
            meta.getPersistentDataContainer().set(EntityTag.GAME_ITEM,
                    org.bukkit.persistence.PersistentDataType.STRING, tag);
            item.setItemMeta(meta);
        }
        return item;
    }
}
