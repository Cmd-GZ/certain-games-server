package com.disaster.util;

/**
 * 聊天栏矩形框：按像素宽度排版（ASCII 约 6px、空格 4px、中文 9px），
 * 标题两侧的 '=' 数量完全一致，颜色码不计宽。
 */
public final class ChatFrame {

    /** 框宽（像素）。默认聊天栏大约 200px 可见宽度。 */
    private static final int WIDTH_PX = 200;
    private static final int CHAR_PX = 6;
    private static final int SPACE_PX = 4;

    private ChatFrame() {
    }

    public static String border(String color) {
        return color + "=".repeat(WIDTH_PX / CHAR_PX);
    }

    /** 把一行内容用前置空格居中到框宽。 */
    public static String line(String legacyText) {
        int textPx = width(legacyText);
        int spaces = Math.max(0, (WIDTH_PX - textPx) / 2) / SPACE_PX;
        return " ".repeat(spaces) + legacyText;
    }

    /** 可见宽度（像素）；& 与 § 颜色码跳过。 */
    public static int width(String text) {
        if (text == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '§' || ch == '&') {
                i++;
                continue;
            }
            total += charPx(ch);
        }
        return total;
    }

    private static int charPx(char ch) {
        if (ch == ' ') {
            return SPACE_PX;
        }
        if (ch >= 0x21 && ch <= 0x7E) {
            return CHAR_PX;
        }
        return 9;
    }
}
