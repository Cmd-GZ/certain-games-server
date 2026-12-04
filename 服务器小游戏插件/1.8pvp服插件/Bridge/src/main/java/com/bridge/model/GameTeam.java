package com.bridge.model;

import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * 两支队伍。战桥只有两边，一边一座岛。
 */
public enum GameTeam {

    RED("红队", "§c", ChatColor.RED, (short) 14),
    BLUE("蓝队", "§9", ChatColor.BLUE, (short) 11);

    private final String display;
    private final String color;
    private final ChatColor chatColor;
    private final short woolData;

    GameTeam(String display, String color, ChatColor chatColor, short woolData) {
        this.display = display;
        this.color = color;
        this.chatColor = chatColor;
        this.woolData = woolData;
    }

    public String display() {
        return display;
    }

    public String color() {
        return color;
    }

    public ChatColor chatColor() {
        return chatColor;
    }

    /** 带颜色的队名，例如 “§c红队”。 */
    public String colored() {
        return color + display;
    }

    public ItemStack wool(int amount) {
        return new ItemStack(Material.WOOL, Math.max(1, amount), woolData);
    }

    /** 皮革盔甲染色值：红队偏暗红、蓝队偏深蓝，1.8 的皮革只能染到这种亮度。 */
    public Color leatherColor() {
        return this == RED ? Color.fromRGB(0xB3261E) : Color.fromRGB(0x2D5FA8);
    }

    public GameTeam other() {
        return this == RED ? BLUE : RED;
    }

    public int index() {
        return this == RED ? 0 : 1;
    }

    public static GameTeam byIndex(int index) {
        return index == 0 ? RED : BLUE;
    }
}
