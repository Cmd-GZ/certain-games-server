package com.bridge.util;

import org.bukkit.ChatColor;

/**
 * 文本工具：颜色代码、时间格式化等。
 */
public final class Text {

    private Text() {
    }

    /** 把 & 颜色代码转换成 § 颜色代码。 */
    public static String color(String text) {
        return text == null ? "" : ChatColor.translateAlternateColorCodes('&', text);
    }

    /** 去掉颜色代码。 */
    public static String strip(String text) {
        return ChatColor.stripColor(color(text));
    }

    /** 把秒数格式化为 mm:ss。 */
    public static String mmss(int seconds) {
        if (seconds < 0) {
            seconds = 0;
        }
        int m = seconds / 60;
        int s = seconds % 60;
        return (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s;
    }

    /** 居中(用于计分板分区线)。 */
    public static String line(String text) {
        return "§7§m" + text;
    }

    /** 把多个字符串用分隔符拼接(跳过 null)。 */
    public static String join(String separator, Iterable<String> parts) {
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part == null) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(separator);
            }
            builder.append(part);
        }
        return builder.toString();
    }
}
