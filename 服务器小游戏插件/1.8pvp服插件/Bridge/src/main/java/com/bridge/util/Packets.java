package com.bridge.util;

import net.minecraft.server.v1_8_R3.ChatComponentText;
import net.minecraft.server.v1_8_R3.IChatBaseComponent;
import net.minecraft.server.v1_8_R3.PacketPlayOutChat;
import net.minecraft.server.v1_8_R3.PacketPlayOutPlayerListHeaderFooter;
import net.minecraft.server.v1_8_R3.PacketPlayOutTitle;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;

/**
 * 1.8.8 原生数据包封装：标题、动作栏、TAB 页眉页脚。
 * <p>
 * 全部走 NMS，避免依赖 ProtocolLib；反射失败时静默降级(只影响显示)。
 */
public final class Packets {

    private static Field headerField;
    private static Field footerField;

    static {
        try {
            headerField = PacketPlayOutPlayerListHeaderFooter.class.getDeclaredField("a");
            headerField.setAccessible(true);
            footerField = PacketPlayOutPlayerListHeaderFooter.class.getDeclaredField("b");
            footerField.setAccessible(true);
        } catch (Throwable t) {
            headerField = null;
            footerField = null;
        }
    }

    private Packets() {
    }

    private static IChatBaseComponent json(String legacyText) {
        String text = Text.color(legacyText).replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n");
        return IChatBaseComponent.ChatSerializer.a("{\"text\":\"" + text + "\"}");
    }

    /** 发送标题 + 副标题。 */
    public static void title(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        if (player == null || !player.isOnline()) {
            return;
        }
        try {
            Object connection = connection(player);
            if (connection == null) {
                return;
            }
            send(player, new PacketPlayOutTitle(PacketPlayOutTitle.EnumTitleAction.TIMES,
                    (IChatBaseComponent) null, fadeIn, stay, fadeOut));
            if (title != null && !title.isEmpty()) {
                send(player, new PacketPlayOutTitle(PacketPlayOutTitle.EnumTitleAction.TITLE, json(title)));
            }
            if (subtitle != null && !subtitle.isEmpty()) {
                send(player, new PacketPlayOutTitle(PacketPlayOutTitle.EnumTitleAction.SUBTITLE, json(subtitle)));
            }
        } catch (Throwable ignored) {
            // 显示失败不影响游戏逻辑
        }
    }

    /** 发送动作栏消息(物品栏上方)。 */
    public static void actionBar(Player player, String text) {
        if (player == null || !player.isOnline() || text == null) {
            return;
        }
        try {
            send(player, new PacketPlayOutChat(json(text), (byte) 2));
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /** 设置 TAB 页眉/页脚(可传 null 表示留空)。 */
    public static void tab(Player player, String header, String footer) {
        if (player == null || !player.isOnline() || headerField == null) {
            return;
        }
        try {
            PacketPlayOutPlayerListHeaderFooter packet = new PacketPlayOutPlayerListHeaderFooter();
            headerField.set(packet, header == null ? new ChatComponentText("") : json(header));
            footerField.set(packet, footer == null ? new ChatComponentText("") : json(footer));
            send(player, packet);
        } catch (Throwable ignored) {
            // ignore
        }
    }

    private static Object connection(Player player) {
        return ((CraftPlayer) player).getHandle().playerConnection;
    }

    private static void send(Player player, net.minecraft.server.v1_8_R3.Packet<?> packet) {
        ((CraftPlayer) player).getHandle().playerConnection.sendPacket(packet);
    }
}
