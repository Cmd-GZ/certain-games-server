package com.npcmenu.util;

import com.npcmenu.NpcMenuPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 游戏内聊天框输入：关闭界面 -> 提示 -> 下一条聊天内容作为输入。
 */
public class ChatInput implements Listener {

    private final NpcMenuPlugin plugin;
    private final Map<UUID, Entry> pending = new ConcurrentHashMap<UUID, Entry>();

    public ChatInput(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    private static class Entry {
        final Consumer<String> action;
        int taskId;

        Entry(Consumer<String> action) {
            this.action = action;
        }
    }

    /**
     * 向玩家要一段输入。
     *
     * @param what   提示内容，例如“新的名字”
     * @param action 收到输入后的回调，已经在主线程
     */
    public void ask(final Player player, String what, final Consumer<String> action) {
        Entry entry = new Entry(action);
        entry.taskId = Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                Entry removed = pending.remove(player.getUniqueId());
                if (removed != null) {
                    plugin.getMsg().send(player, "input-timeout");
                }
            }
        }, 20L * 60L).getTaskId();
        pending.put(player.getUniqueId(), entry);
        plugin.getMsg().send(player, "input-prompt", "what", what);
    }

    public boolean isWaiting(Player player) {
        return player != null && pending.containsKey(player.getUniqueId());
    }

    public void cancel(Player player) {
        if (player == null) {
            return;
        }
        Entry entry = pending.remove(player.getUniqueId());
        if (entry != null) {
            Bukkit.getScheduler().cancelTask(entry.taskId);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        final Player player = event.getPlayer();
        final Entry entry = pending.remove(player.getUniqueId());
        if (entry == null) {
            return;
        }
        event.setCancelled(true);
        Bukkit.getScheduler().cancelTask(entry.taskId);
        final String message = event.getMessage();
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (message.equalsIgnoreCase("cancel") || message.equals("取消")) {
                    plugin.getMsg().send(player, "input-cancelled");
                    return;
                }
                entry.action.accept(message);
            }
        });
    }
}
