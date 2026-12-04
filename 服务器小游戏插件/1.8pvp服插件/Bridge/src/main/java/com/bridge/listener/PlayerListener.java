package com.bridge.listener;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import com.bridge.npc.ClickInterceptor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * 玩家生命周期：加入、退出、换世界。
 */
public class PlayerListener implements Listener {

    private final BridgePlugin plugin;

    public PlayerListener(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onJoin(PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        event.setJoinMessage(null);
        plugin.stats().getOrCreate(player);
        plugin.lobby().onJoin(player);
        ClickInterceptor.inject(plugin, player);
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                ClickInterceptor.inject(plugin, player);
                plugin.npcs().refresh(player);
                plugin.tab().update(player);
            }
        }, 5L);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onQuit(PlayerQuitEvent event) {
        handleQuit(event.getPlayer());
        event.setQuitMessage(null);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onKick(PlayerKickEvent event) {
        handleQuit(event.getPlayer());
    }

    private void handleQuit(Player player) {
        try {
            plugin.lobby().onQuit(player);
        } catch (Throwable t) {
            plugin.debug("退出处理异常: " + t);
        }
        ClickInterceptor.uninject(player);
        plugin.npcs().renderer().forget(player);
        plugin.score().remove(player);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (!player.isOnline()) {
            return;
        }
        plugin.npcs().refresh(player);
        Match match = plugin.games().matchOf(player);
        // 对局中被外部传送走（例如 /bw lobby、/hub）时自动判负并清掉战桥状态
        if (match != null && !match.arena().isWorld(player.getWorld())) {
            match.quit(player, true);
            plugin.games().forget(player.getUniqueId());
            match = null;
        }
        // 观战中被传送出地图世界：清掉观战状态，别把观战面板/TERRAIN 状态带到别的世界
        Match watching = plugin.games().spectatingOf(player);
        if (watching != null && !watching.arena().isWorld(player.getWorld())) {
            plugin.games().stopSpectatingQuiet(player.getUniqueId());
            if (player.getGameMode() == GameMode.SPECTATOR) {
                player.setGameMode(GameMode.ADVENTURE);
            }
            watching = null;
        }
        if (match == null && plugin.games().inQueue(player) && !plugin.lobby().isInLobbyWorld(player)) {
            plugin.games().leaveQueueQuiet(player);
        }
        if (match == null && watching != null) {
            // 刚进/出观战世界：重刷观战面板与 TAB
            plugin.score().remove(player);
            plugin.tab().update(player);
        } else if (match == null) {
            if (plugin.lobby().isInLobbyWorld(player)) {
                plugin.lobby().teleport(player);
            } else {
                plugin.score().remove(player);
                plugin.tab().reset(player);
            }
        }
    }
}
