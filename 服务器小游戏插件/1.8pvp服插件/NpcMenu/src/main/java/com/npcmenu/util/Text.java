package com.npcmenu.util;

import org.bukkit.ChatColor;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本、数字解析小工具。
 */
public final class Text {

    private Text() {
    }

    public static String color(String input) {
        return input == null ? "" : ChatColor.translateAlternateColorCodes('&', input);
    }

    public static String strip(String input) {
        return ChatColor.stripColor(color(input));
    }

    public static int toInt(String input, int def) {
        try {
            return Integer.parseInt(input.trim());
        } catch (Exception e) {
            return def;
        }
    }

    public static long toLong(String input, long def) {
        try {
            return Long.parseLong(input.trim());
        } catch (Exception e) {
            return def;
        }
    }

    public static double toDouble(String input, double def) {
        try {
            return Double.parseDouble(input.trim());
        } catch (Exception e) {
            return def;
        }
    }

    public static String join(String[] args, int from) {
        return join(args, from, " ");
    }

    public static String join(String[] args, int from, String separator) {
        if (args == null || from >= args.length) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(args[i]);
        }
        return sb.toString();
    }

    public static List<String> split(String input, String separator) {
        List<String> out = new ArrayList<String>();
        if (input == null || input.trim().isEmpty()) {
            return out;
        }
        for (String part : input.split(java.util.regex.Pattern.quote(separator))) {
            out.add(part);
        }
        return out;
    }

    public static String cut(String input, int max) {
        if (input == null) {
            return "";
        }
        if (input.length() <= max) {
            return input;
        }
        return input.substring(0, Math.max(0, max - 1)) + "…";
    }

    public static String format(double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    public static String validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,32}") ? id : null;
    }
}
