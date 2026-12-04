package com.deathswap;

import com.hub.util.Chat;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** 统一消息出口，前缀固定为 [死亡交换]。 */
public final class Msg {

    public static final String PREFIX = "&6[死亡交换]&r ";

    private Msg() {
    }

    public static void send(CommandSender target, String msg) {
        Chat.send(target, PREFIX + msg);
    }

    public static void broadcast(String msg) {
        Chat.broadcast(PREFIX + msg);
    }

    public static void title(Player player, String title, String subtitle) {
        Chat.title(player, title, subtitle);
    }

    public static void actionBar(Player player, String msg) {
        Chat.actionBar(player, msg);
    }
}
