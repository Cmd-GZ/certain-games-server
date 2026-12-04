package com.luckybedwars;

import org.bukkit.Material;

/**
 * 起床战争的两支队伍。颜色/方块/床都从这里取，避免各处写死。
 */
public enum Team {

    RED("红队", "&c", 'c', Material.RED_CONCRETE, Material.RED_WOOL, Material.RED_BED),
    BLUE("蓝队", "&9", '9', Material.BLUE_CONCRETE, Material.BLUE_WOOL, Material.BLUE_BED);

    private final String label;
    private final String color;
    private final char colorChar;
    private final Material concrete;
    private final Material wool;
    private final Material bed;

    Team(String label, String color, char colorChar, Material concrete, Material wool, Material bed) {
        this.label = label;
        this.color = color;
        this.colorChar = colorChar;
        this.concrete = concrete;
        this.wool = wool;
        this.bed = bed;
    }

    /** 中文名（红队 / 蓝队）。 */
    public String label() {
        return label;
    }

    /** 带 & 的颜色前缀（&c / &9）。 */
    public String color() {
        return color;
    }

    /** 给 HubCore tab 用的颜色字符（c / 9）。 */
    public char colorChar() {
        return colorChar;
    }

    public Material concrete() {
        return concrete;
    }

    public Material wool() {
        return wool;
    }

    public Material bed() {
        return bed;
    }

    /** 带颜色的队名，例如 "&c红队"。 */
    public String colored() {
        return color + label;
    }

    public Team opposite() {
        return this == RED ? BLUE : RED;
    }

    /** 从命令参数解析（red / blue / 红 / 蓝），无法识别返回 null。 */
    public static Team parse(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toLowerCase();
        return switch (s) {
            case "red", "r", "红", "红队" -> RED;
            case "blue", "b", "蓝", "蓝队" -> BLUE;
            default -> null;
        };
    }
}
