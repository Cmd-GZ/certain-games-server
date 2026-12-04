package com.npcmenu;

import com.npcmenu.npc.ClickInterceptor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * 玩家进出服务器时挂/摘点击拦截器，并刷新 NPC 可见性。
 */
public class PlayerListener implements Listener {

    private final NpcMenuPlugin plugin;

    public PlayerListener(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        // 等客户端把世界加载完再注入并渲染
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                ClickInterceptor.inject(plugin, player);
                plugin.getNpcRenderer().refresh(player);
            }
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        try {
            ClickInterceptor.uninject(player);
        } catch (Throwable ignored) {
            // 玩家管线可能已经断开
        }
        plugin.getNpcRenderer().onQuit(player);
        plugin.getNpcManager().onQuit(player);
        plugin.getChatInput().cancel(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        final Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    ClickInterceptor.inject(plugin, player);
                    plugin.getNpcRenderer().refresh(player);
                }
            }
        }, 10L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        final Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    ClickInterceptor.inject(plugin, player);
                    plugin.getNpcRenderer().refresh(player);
                }
            }
        }, 10L);
    }
}
