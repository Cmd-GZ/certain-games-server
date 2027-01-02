package com.hub;

import com.hub.region.RegionRegistry;
import com.hub.session.PlayerSessions;
import com.hub.session.SessionState;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/** 大厅地形保护按被修改的方块判定，进入天坑、观战或关闭背包锁不会解除保护。 */
final class LobbyProtection implements Listener {
    private final HubCorePlugin plugin;

    LobbyProtection(HubCorePlugin plugin) {
        this.plugin = plugin;
    }

    private boolean protectedBlock(Player player, Block block) {
        return !player.isOp() && block.getWorld().getName().equals(plugin.getConfig().getString("lobby.world", "world"));
    }

    // 搭路练习与主城共用世界。只把本人当前路线范围内的拆放交给 PracticeRoom。
    private boolean practice(Player player, Block block) {
        var session = PlayerSessions.sessionOf(player.getUniqueId());
        if (session == null || session.state() != SessionState.RUNNING || !"bridgepractice".equals(session.gameKey())) {
            return false;
        }
        var area = RegionRegistry.regionAt(block.getLocation());
        return area != null && area.gameKey().equals(session.gameKey()) && area.arenaName().equals(session.arenaName());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent event) {
        if (protectedBlock(event.getPlayer(), event.getBlock()) && !practice(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void placeBlock(BlockPlaceEvent event) {
        if (protectedBlock(event.getPlayer(), event.getBlockPlaced())
                && !practice(event.getPlayer(), event.getBlockPlaced())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void empty(PlayerBucketEmptyEvent event) {
        if (protectedBlock(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void fill(PlayerBucketFillEvent event) {
        if (protectedBlock(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void ignite(BlockIgniteEvent event) {
        if (event.getPlayer() != null && protectedBlock(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void trample(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() == Action.PHYSICAL && block != null && block.getType() == Material.FARMLAND
                && protectedBlock(event.getPlayer(), block)) {
            event.setCancelled(true);
        }
    }
}
