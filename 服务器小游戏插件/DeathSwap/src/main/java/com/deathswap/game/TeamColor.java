package com.deathswap.game;

import org.bukkit.Material;

/** 团队颜色（最多 4 队）。 */
public enum TeamColor {

    RED("红队", "c", Material.RED_WOOL),
    BLUE("蓝队", "9", Material.BLUE_WOOL),
    GREEN("绿队", "a", Material.LIME_WOOL),
    YELLOW("黄队", "e", Material.YELLOW_WOOL);

    private final String display;
    private final String colorCode;
    private final Material wool;

    TeamColor(String display, String colorCode, Material wool) {
        this.display = display;
        this.colorCode = colorCode;
        this.wool = wool;
    }

    public String display() {
        return display;
    }

    /** legacy 颜色代码字符，如 "c"。 */
    public String colorCode() {
        return colorCode;
    }

    public Material wool() {
        return wool;
    }

    public String colored() {
        return "&" + colorCode + display;
    }

    public static TeamColor forIndex(int index) {
        TeamColor[] values = values();
        return values[Math.floorMod(index, values.length)];
    }
}
