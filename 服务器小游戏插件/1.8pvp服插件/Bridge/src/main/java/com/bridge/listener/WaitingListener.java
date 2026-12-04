package com.bridge.listener;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import com.bridge.game.WaitingItems;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

/**
 * 战桥等待厅道具：准备 / 选择队伍 / 快速开始(OP) / 退出床。
 * <p>
 * 注册在 LobbyListener 之后，优先级 HIGHEST：场地里 LobbyListener 不拦截，
 * 这里只认自己发出去的那几件道具，其余右键原样放行。
 */
public class WaitingListener implements Listener {

    private final BridgePlugin plugin;

    public WaitingListener(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        Match match = plugin.games().matchOf(player);
        if (match == null || match.state() != Match.State.WAITING) {
            return;
        }
        ItemStack item = event.getItem();
        if (!WaitingItems.isWaitingItem(item)) {
            return;
        }
        event.setCancelled(true);
        String name = WaitingItems.nameOf(item);
        if (WaitingItems.NAME_READY.equals(name) || WaitingItems.NAME_READIED.equals(name)) {
            match.toggleReady(player);
        } else if (WaitingItems.NAME_TEAM.equals(name)) {
            plugin.menu().openTeams(player);
        } else if (WaitingItems.NAME_START.equals(name)) {
            if (!player.hasPermission("bridge.admin")) {
                return;
            }
            if (match.forceBegin()) {
                plugin.lang().send(player, "admin.started", "id", match.arena().id());
            }
        } else if (WaitingItems.NAME_LEAVE.equals(name)) {
            plugin.games().leave(player);
        }
    }
}
