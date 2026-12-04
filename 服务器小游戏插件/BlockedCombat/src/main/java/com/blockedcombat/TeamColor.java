package com.blockedcombat;

import org.bukkit.Material;

/** 惊天矿工团队伍颜色（最多 4 队）。 */
public enum TeamColor {

    RED("红队", "c", Material.RED_WOOL),
    BLUE("蓝队", "b", Material.LIGHT_BLUE_WOOL),
    GREEN("绿队", "a", Material.LIME_WOOL),
    YELLOW("黄队", "e", Material.YELLOW_WOOL);

    private final String displayName;
    private final String colorCode;
    private final Material wool;

    TeamColor(String displayName, String colorCode, Material wool) {
        this.displayName = displayName;
        this.colorCode = colorCode;
        this.wool = wool;
    }

    public String getDisplayName() {
        return displayName;
    }

    /** 不带 & 的颜色代码字符，如 "c"。 */
    public String getColorCode() {
        return colorCode;
    }

    public Material getWool() {
        return wool;
    }

    public String colored(String text) {
        return "&" + colorCode + text;
    }

    public static TeamColor byIndex(int index) {
        TeamColor[] all = values();
        return all[Math.floorMod(index, all.length)];
    }
}
